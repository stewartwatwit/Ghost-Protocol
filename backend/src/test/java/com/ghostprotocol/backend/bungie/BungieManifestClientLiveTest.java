package com.ghostprotocol.backend.bungie;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the client against real Bungie's manifest. Off unless
 * BUNGIE_LIVE_TEST=true, and needs BUNGIE_API_KEY. Downloads about 24 MB.
 */
@EnabledIfEnvironmentVariable(named = "BUNGIE_LIVE_TEST", matches = "true")
class BungieManifestClientLiveTest {

    @Test
    void fetchesTheCurrentManifestsWeapons() {
        BungieManifestClient client = new BungieManifestClient("https://www.bungie.net",
                System.getenv("BUNGIE_API_KEY"), 600_000_000, Duration.ofSeconds(10), Duration.ofSeconds(60));

        DestinyManifest manifest = client.fetchManifest();
        assertThat(manifest.version()).isNotBlank();

        List<ManifestWeapon> weapons = client.fetchWeapons(manifest.worldContentPath());
        System.out.println("Manifest " + manifest.version() + ": " + weapons.size() + " weapons");
        assertThat(weapons).hasSizeGreaterThan(1000);
        // Vex Mythoclast and Fighting Lion, both resolved in the M0 PoC.
        assertThat(weapons).extracting(ManifestWeapon::itemHash).contains(4289226715L, 3549153978L);
    }
}
