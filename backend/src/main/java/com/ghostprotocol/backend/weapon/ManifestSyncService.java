package com.ghostprotocol.backend.weapon;

import com.ghostprotocol.backend.bungie.BungieManifestClient;
import com.ghostprotocol.backend.bungie.DestinyManifest;
import com.ghostprotocol.backend.bungie.ManifestWeapon;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Brings weapon_definition up to date with Bungie's manifest. The download is
 * finished before ManifestRefreshWriter opens its transaction, so no database
 * connection is held while Bungie is being read.
 */
@Service
public class ManifestSyncService {

    private final BungieManifestClient manifestClient;
    private final ManifestVersionRepository versionRepository;
    private final ManifestRefreshWriter writer;

    ManifestSyncService(BungieManifestClient manifestClient, ManifestVersionRepository versionRepository,
            ManifestRefreshWriter writer) {
        this.manifestClient = manifestClient;
        this.versionRepository = versionRepository;
        this.writer = writer;
    }

    public void sync() {
        DestinyManifest manifest = manifestClient.fetchManifest();
        boolean current = versionRepository.findFirstByLocaleOrderBySyncedAtDesc(ManifestVersion.ENGLISH)
                .map(latest -> latest.getVersion().equals(manifest.version()))
                .orElse(false);
        if (current) {
            return;
        }
        List<ManifestWeapon> weapons = manifestClient.fetchWeapons(manifest.worldContentPath());
        writer.apply(manifest.version(), weapons);
    }
}
