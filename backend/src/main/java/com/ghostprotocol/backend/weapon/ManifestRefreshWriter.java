package com.ghostprotocol.backend.weapon;

import com.ghostprotocol.backend.bungie.ManifestWeapon;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The single transaction of a manifest refresh: all of it is saved or none of
 * it. Writes are plain batched JDBC, because Hibernate can't batch inserts into
 * an identity column, and there are thousands of weapons.
 */
@Component
class ManifestRefreshWriter {

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbcTemplate;
    private final WeaponDefinitionRepository weaponRepository;
    private final ManifestVersionRepository versionRepository;

    ManifestRefreshWriter(JdbcTemplate jdbcTemplate, WeaponDefinitionRepository weaponRepository,
            ManifestVersionRepository versionRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.weaponRepository = weaponRepository;
        this.versionRepository = versionRepository;
    }

    @Transactional
    void apply(String version, List<ManifestWeapon> weapons) {
        Instant now = Instant.now();
        OffsetDateTime timestamp = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        Set<Long> stored = weaponRepository.findAllItemHashes();

        // A report save may add a placeholder for one of these after the read above, so the insert
        // skips conflicts and the update that follows fills every listed weapon. Both sides insert
        // in hash order, so they can't deadlock.
        List<ManifestWeapon> added = weapons.stream()
                .filter(weapon -> !stored.contains(weapon.itemHash()))
                .sorted(Comparator.comparing(ManifestWeapon::itemHash))
                .toList();

        jdbcTemplate.batchUpdate("""
                insert into weapon_definition (display_name, icon_path, item_type, damage_type, tier_type,
                    manifest_version, is_active, created_at, updated_at, item_hash)
                values (?, ?, ?, ?, ?, ?, true, ?, ?, ?)
                on conflict do nothing""", added, BATCH_SIZE, (statement, weapon) -> {
            setColumns(statement, weapon, version);
            statement.setObject(7, timestamp);
            statement.setObject(8, timestamp);
            statement.setLong(9, weapon.itemHash());
        });
        jdbcTemplate.batchUpdate("""
                update weapon_definition set display_name = ?, icon_path = ?, item_type = ?, damage_type = ?,
                    tier_type = ?, manifest_version = ?, is_active = true, updated_at = ?
                where item_hash = ?""", weapons, BATCH_SIZE, (statement, weapon) -> {
            setColumns(statement, weapon, version);
            statement.setObject(7, timestamp);
            statement.setLong(8, weapon.itemHash());
        });

        // Retired, never deleted: past usage rows point at them.
        Set<Long> dropped = new HashSet<>(stored);
        weapons.forEach(weapon -> dropped.remove(weapon.itemHash()));
        jdbcTemplate.batchUpdate(
                "update weapon_definition set is_active = false, updated_at = ? where item_hash = ? and is_active",
                dropped, BATCH_SIZE, (statement, itemHash) -> {
                    statement.setObject(1, timestamp);
                    statement.setLong(2, itemHash);
                });

        // Last, so a version is only on record once everything from it is saved.
        // A version Bungie has gone back to already has its row.
        ManifestVersion applied = versionRepository.findByVersion(version).orElseGet(ManifestVersion::new);
        applied.setVersion(version);
        applied.setLocale(ManifestVersion.ENGLISH);
        applied.setSyncedAt(now);
        versionRepository.save(applied);
    }

    /** The first six parameters, which the insert and the update share. */
    private static void setColumns(PreparedStatement statement, ManifestWeapon weapon, String version)
            throws SQLException {
        statement.setString(1, weapon.displayName());
        statement.setString(2, weapon.iconPath());
        statement.setString(3, weapon.itemType());
        statement.setObject(4, weapon.damageType(), Types.SMALLINT);
        statement.setObject(5, weapon.tierType(), Types.SMALLINT);
        statement.setString(6, version);
    }
}
