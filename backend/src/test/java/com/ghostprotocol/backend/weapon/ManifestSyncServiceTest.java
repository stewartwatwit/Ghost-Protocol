package com.ghostprotocol.backend.weapon;

import com.ghostprotocol.backend.bungie.TrustWireMockCertificate;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doReturn;

/**
 * The manifest sync end to end: WireMock is Bungie, the repositories are real
 * ones on H2, and what is asserted is what ends up in the two tables.
 */
@SpringBootTest
@ExtendWith(TrustWireMockCertificate.class)
class ManifestSyncServiceTest {

    /** Longer than the column Hibernate creates on H2. */
    private static final String TOO_LONG = "x".repeat(300);

    @RegisterExtension
    static WireMockExtension bungie = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().dynamicHttpsPort())
            .build();

    @DynamicPropertySource
    static void bungieUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", () -> "https://localhost:" + bungie.getRuntimeInfo().getHttpsPort());
        registry.add("bungie.manifest.max-uncompressed-bytes", () -> "20000");
        registry.add("bungie.manifest.read-timeout", () -> "1s");
    }

    @Autowired
    private ManifestSyncService syncService;

    @SpyBean
    private WeaponDefinitionRepository weapons;

    @Autowired
    private WeaponDefinitionLookup lookup;

    @Autowired
    private ManifestVersionRepository versions;

    @BeforeEach
    void emptyTheTables() {
        weapons.deleteAll();
        versions.deleteAll();
    }

    @Test
    void anEmptyTableIsFilledWithWeaponsOnlyAndTheVersionIsRecorded() {
        publish("v1", content(weapon(1, "Ace"), armor(2, "Helm"), weapon(3, "")));

        syncService.sync();

        assertThat(weapons.findAll())
                .extracting(WeaponDefinition::getItemHash, WeaponDefinition::getDisplayName,
                        WeaponDefinition::getIconPath, WeaponDefinition::getItemType,
                        WeaponDefinition::getDamageType, WeaponDefinition::getTierType,
                        WeaponDefinition::getManifestVersion, WeaponDefinition::isActive)
                .containsExactlyInAnyOrder(
                        tuple(1L, "Ace", "/icons/1.jpg", "Hand Cannon", 2, 6, "v1", true),
                        tuple(3L, "", "/icons/3.jpg", "Hand Cannon", 2, 6, "v1", true));
        assertThat(versions.findAll()).extracting(ManifestVersion::getVersion, ManifestVersion::getLocale)
                .containsExactly(tuple("v1", "en"));
    }

    @Test
    void aFailurePartwayThroughSavingRollsBackEveryWrite() {
        // Weapon 3's name doesn't fit the column, so its insert fails after the first two.
        publish("v1", content(weapon(1, "Ace"), weapon(2, "Deuce"), weapon(3, TOO_LONG)));

        assertThatThrownBy(syncService::sync).isInstanceOf(RuntimeException.class);

        assertThat(weapons.count()).isZero();
        assertThat(versions.count()).isZero();
    }

    @Test
    void theSameVersionDownloadsNothingAndWritesNothing() {
        publish("v1", content(weapon(1, "Ace")));
        syncService.sync();
        Instant written = stored(1).getUpdatedAt();
        bungie.resetRequests();

        syncService.sync();

        bungie.verify(0, getRequestedFor(urlEqualTo("/content/v1.json")));
        assertThat(stored(1).getUpdatedAt()).isEqualTo(written);
        assertThat(versions.count()).isEqualTo(1);
    }

    @Test
    void aNewVersionUpdatesWeaponsInPlaceAndAddsNewOnes() {
        publish("v1", content(weapon(1, "Ace")));
        syncService.sync();
        WeaponDefinition before = stored(1);

        publish("v2", content(weapon(1, "Ace Reforged"), weapon(2, "Deuce")));
        syncService.sync();

        WeaponDefinition after = stored(1);
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getDisplayName()).isEqualTo("Ace Reforged");
        assertThat(after.getManifestVersion()).isEqualTo("v2");
        assertThat(after.getUpdatedAt()).isAfter(before.getUpdatedAt());
        assertThat(stored(2).getDisplayName()).isEqualTo("Deuce");
        assertThat(weapons.count()).isEqualTo(2);
        assertThat(versions.findAll()).extracting(ManifestVersion::getVersion).containsExactlyInAnyOrder("v1", "v2");
    }

    @Test
    void aFailedRefreshKeepsTheOldRowsAndVersionAndTheNextRunTriesAgain() {
        publish("v1", content(weapon(1, "Ace"), weapon(3, "Trey")));
        syncService.sync();

        // Weapon 3's update fails after weapon 2 is inserted and weapon 1 updated.
        publish("v2", content(weapon(1, "Ace Reforged"), weapon(2, "Deuce"), weapon(3, TOO_LONG)));
        assertThatThrownBy(syncService::sync).isInstanceOf(RuntimeException.class);

        assertThat(weapons.findAll())
                .extracting(WeaponDefinition::getDisplayName, WeaponDefinition::getManifestVersion)
                .containsExactlyInAnyOrder(tuple("Ace", "v1"), tuple("Trey", "v1"));
        assertThat(versions.findAll()).extracting(ManifestVersion::getVersion).containsExactly("v1");

        publish("v2", content(weapon(1, "Ace Reforged")));
        syncService.sync();

        assertThat(stored(1).getDisplayName()).isEqualTo("Ace Reforged");
    }

    @Test
    void aPlaceholderAddedAfterTheStoredHashesAreReadIsFilledIn() {
        Long id = lookup.idsByItemHash(List.of(1L)).get(1L);
        // What the refresh sees if a report save commits the placeholder just after this read.
        doReturn(Set.of()).when(weapons).findAllItemHashes();
        publish("v1", content(weapon(1, "Ace"), weapon(2, "Deuce")));

        syncService.sync();

        assertThat(stored(1)).extracting(WeaponDefinition::getId, WeaponDefinition::getDisplayName,
                WeaponDefinition::getManifestVersion, WeaponDefinition::isActive)
                .containsExactly(id, "Ace", "v1", true);
        assertThat(stored(2).getDisplayName()).isEqualTo("Deuce");
        assertThat(versions.count()).isEqualTo(1);
    }

    @Test
    void goingBackToAnEarlierVersionAppliesItAgain() {
        publish("v1", content(weapon(1, "Ace")));
        syncService.sync();
        publish("v2", content(weapon(1, "Ace Reforged")));
        syncService.sync();

        publish("v1", content(weapon(1, "Ace")));
        syncService.sync();
        bungie.resetRequests();
        syncService.sync();

        assertThat(stored(1).getDisplayName()).isEqualTo("Ace");
        bungie.verify(0, getRequestedFor(urlEqualTo("/content/v1.json")));
    }

    @Test
    void aDroppedWeaponIsRetiredAndRestoredIfItReturns() {
        publish("v1", content(weapon(1, "Ace"), weapon(2, "Deuce")));
        syncService.sync();
        Long id = stored(2).getId();

        publish("v2", content(weapon(1, "Ace")));
        syncService.sync();

        assertThat(stored(2)).extracting(WeaponDefinition::getId, WeaponDefinition::isActive,
                WeaponDefinition::getManifestVersion).containsExactly(id, false, "v1");
        assertThat(stored(1).isActive()).isTrue();

        publish("v3", content(weapon(1, "Ace"), weapon(2, "Deuce")));
        syncService.sync();

        assertThat(stored(2)).extracting(WeaponDefinition::getId, WeaponDefinition::isActive,
                WeaponDefinition::getManifestVersion).containsExactly(id, true, "v3");
        assertThat(weapons.count()).isEqualTo(2);
    }

    @Test
    void aFileThatIsNotServedOverHttpsIsNeverRequested() {
        String insecure = "http://localhost:" + bungie.getPort() + "/content/v1.json";
        publishManifest("v1", insecure);
        bungie.stubFor(get(urlEqualTo("/content/v1.json")).willReturn(okJson(content(weapon(1, "Ace")))));

        assertThatThrownBy(syncService::sync).hasMessageContaining("isn't HTTPS");

        bungie.verify(0, getRequestedFor(urlEqualTo("/content/v1.json")));
        assertNothingSaved();
    }

    @Test
    void aFileOverTheSizeCapSavesNothing() {
        publish("v1", content(weapon(1, "Ace"), weapon(2, "x".repeat(30_000))));

        assertThatThrownBy(syncService::sync).hasStackTraceContaining("larger than the allowed size");

        assertNothingSaved();
    }

    @Test
    void aSmallGzipThatExpandsPastTheCapSavesNothing() throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(content(weapon(1, "x".repeat(1_000_000))).getBytes(StandardCharsets.UTF_8));
        }
        assertThat(compressed.size()).isLessThan(20_000);
        publishManifest("v1", "/content/v1.json");
        bungie.stubFor(get(urlEqualTo("/content/v1.json")).willReturn(
                aResponse().withHeader("Content-Encoding", "gzip").withBody(compressed.toByteArray())));

        assertThatThrownBy(syncService::sync).hasStackTraceContaining("larger than the allowed size");

        assertNothingSaved();
    }

    @Test
    void aStalledReplySavesNothing() {
        publishManifest("v1", "/content/v1.json");
        bungie.stubFor(get(urlEqualTo("/content/v1.json"))
                .willReturn(okJson(content(weapon(1, "Ace"))).withFixedDelay(3_000)));

        assertThatThrownBy(syncService::sync).hasStackTraceContaining("Read timed out");

        assertNothingSaved();
    }

    private void assertNothingSaved() {
        assertThat(weapons.count()).isZero();
        assertThat(versions.count()).isZero();
    }

    private WeaponDefinition stored(long itemHash) {
        return weapons.findAll().stream()
                .filter(weapon -> weapon.getItemHash() == itemHash)
                .findFirst()
                .orElseThrow();
    }

    private static void publish(String version, String content) {
        String path = "/content/" + version + ".json";
        publishManifest(version, path);
        bungie.stubFor(get(urlEqualTo(path)).willReturn(okJson(content)));
    }

    private static void publishManifest(String version, String contentPath) {
        bungie.stubFor(get(urlEqualTo("/Platform/Destiny2/Manifest/")).willReturn(okJson("""
                {"ErrorCode": 1, "Response": {"version": "%s", "jsonWorldContentPaths": {"en": "%s"}}}
                """.formatted(version, contentPath))));
    }

    private static String content(String... items) {
        return "{\"DestinyInventoryItemDefinition\": {"
                + Arrays.stream(items).collect(Collectors.joining(",")) + "}}";
    }

    private static String weapon(long hash, String name) {
        return entry(Long.toString(hash), hash, 3, name);
    }

    private static String armor(long hash, String name) {
        return entry(Long.toString(hash), hash, 2, name);
    }

    private static String entry(String key, long hash, int itemType, String name) {
        return """
                "%s": {"hash": %d, "itemType": %d, "itemTypeDisplayName": "Hand Cannon",
                 "defaultDamageType": 2, "inventory": {"tierType": 6},
                 "displayProperties": {"name": "%s", "icon": "/icons/%d.jpg"}}
                """.formatted(key, hash, itemType, name, hash);
    }
}
