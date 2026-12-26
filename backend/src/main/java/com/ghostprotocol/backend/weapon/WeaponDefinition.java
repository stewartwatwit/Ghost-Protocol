package com.ghostprotocol.backend.weapon;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * One weapon from the Destiny manifest. Never deleted: a weapon Bungie removes
 * is only marked inactive, so past usage rows stay valid. Written by
 * ManifestRefreshWriter's batched SQL, which sets every column itself, and as a
 * blank placeholder by WeaponDefinitionLookup.
 */
@Entity
@Table(name = "weapon_definition")
public class WeaponDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_hash", nullable = false, unique = true)
    private Long itemHash;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "icon_path")
    private String iconPath;

    @Column(name = "item_type")
    private String itemType;

    @Column(name = "damage_type")
    private Integer damageType;

    @Column(name = "tier_type")
    private Integer tierType;

    @Column(name = "manifest_version", nullable = false)
    private String manifestVersion;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public Long getItemHash() {
        return itemHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getIconPath() {
        return iconPath;
    }

    public String getItemType() {
        return itemType;
    }

    public Integer getDamageType() {
        return damageType;
    }

    public Integer getTierType() {
        return tierType;
    }

    public String getManifestVersion() {
        return manifestVersion;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
