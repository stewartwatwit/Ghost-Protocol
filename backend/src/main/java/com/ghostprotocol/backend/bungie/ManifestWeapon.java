package com.ghostprotocol.backend.bungie;

/** One weapon definition from the manifest. The icon is Bungie's relative path, with no host. */
public record ManifestWeapon(
        long itemHash,
        String displayName,
        String iconPath,
        String itemType,
        Integer damageType,
        Integer tierType) {
}
