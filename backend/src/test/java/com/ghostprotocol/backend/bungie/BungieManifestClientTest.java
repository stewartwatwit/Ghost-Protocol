package com.ghostprotocol.backend.bungie;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/** WireMock stands in for Bungie over HTTPS, so the real client code runs. */
@ExtendWith(TrustWireMockCertificate.class)
class BungieManifestClientTest {

    private static final String CONTENT_PATH = "/common/destiny2_content/json/en/world.json";

    @RegisterExtension
    static WireMockExtension bungie = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().dynamicHttpsPort())
            .build();

    private BungieManifestClient client;
    private byte[] worldContent;

    @BeforeEach
    void setUp() throws IOException {
        client = new BungieManifestClient("https://localhost:" + bungie.getRuntimeInfo().getHttpsPort(),
                "test-api-key", 600_000_000, Duration.ofSeconds(10), Duration.ofSeconds(60));
        try (InputStream in = getClass().getResourceAsStream("/bungie/manifest-world-content.json")) {
            worldContent = in.readAllBytes();
        }
    }

    @Test
    void readsTheVersionAndTheEnglishContentPath() {
        bungie.stubFor(get(urlEqualTo("/Platform/Destiny2/Manifest/")).willReturn(okJson("""
                {"ErrorCode": 1, "Response": {"version": "v1",
                 "jsonWorldContentPaths": {"fr": "/fr.json", "en": "%s"}}}""".formatted(CONTENT_PATH))));

        assertThat(client.fetchManifest()).isEqualTo(new DestinyManifest("v1", CONTENT_PATH));
        bungie.verify(getRequestedFor(urlEqualTo("/Platform/Destiny2/Manifest/"))
                .withHeader("X-API-Key", equalTo("test-api-key")));
    }

    @Test
    void returnsOnlyTheItemSectionsWeaponsWithTheirFieldsMapped() {
        bungie.stubFor(get(urlEqualTo(CONTENT_PATH))
                .willReturn(aResponse().withBody(worldContent).withStatus(200)));

        assertThat(client.fetchWeapons(CONTENT_PATH)).containsExactly(
                new ManifestWeapon(1001, "Test Auto Rifle", "/common/destiny2_content/icons/auto.jpg",
                        "Auto Rifle", 1, 5),
                new ManifestWeapon(1002, "Test Fusion", "/common/destiny2_content/icons/fusion.jpg",
                        "Linear Fusion Rifle", 3, 6),
                new ManifestWeapon(1003, "", null, null, null, null),
                new ManifestWeapon(4294967295L, "", null, null, null, null));
    }

    @Test
    void readsAGzippedReplyTheSameAsAnUncompressedOne() throws IOException {
        bungie.stubFor(get(urlEqualTo(CONTENT_PATH)).willReturn(aResponse().withBody(worldContent)));
        List<ManifestWeapon> plain = client.fetchWeapons(CONTENT_PATH);

        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(worldContent);
        }
        bungie.stubFor(get(urlEqualTo(CONTENT_PATH))
                .withHeader("Accept-Encoding", equalTo("gzip"))
                .willReturn(aResponse().withHeader("Content-Encoding", "gzip").withBody(compressed.toByteArray())));

        assertThat(client.fetchWeapons(CONTENT_PATH)).isEqualTo(plain);
        // The plain stub would answer a request without the header, so check that it was sent.
        bungie.verify(2, getRequestedFor(urlEqualTo(CONTENT_PATH))
                .withHeader("Accept-Encoding", equalTo("gzip")));
    }
}
