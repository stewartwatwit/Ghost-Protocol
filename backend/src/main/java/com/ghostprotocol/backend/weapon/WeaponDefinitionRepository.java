package com.ghostprotocol.backend.weapon;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface WeaponDefinitionRepository extends JpaRepository<WeaponDefinition, Long> {

    @Query("select w.itemHash from WeaponDefinition w")
    Set<Long> findAllItemHashes();

    List<WeaponDefinition> findByItemHashIn(Collection<Long> itemHashes);

    /** A blank, inactive weapon whose manifest version marks it as not from the manifest. */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into weapon_definition (item_hash, display_name, manifest_version, is_active,
                created_at, updated_at)
            values (:itemHash, '', 'placeholder', false, current_timestamp, current_timestamp)
            on conflict do nothing""")
    void insertPlaceholderIfMissing(@Param("itemHash") Long itemHash);
}
