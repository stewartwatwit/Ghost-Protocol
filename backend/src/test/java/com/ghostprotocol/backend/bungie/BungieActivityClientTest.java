package com.ghostprotocol.backend.bungie;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** WireMock stands in for Bungie, one server per host, so the real client code runs. */
class BungieActivityClientTest {

    private static final String HISTORY_URL =
            "/Platform/Destiny2/3/Account/222222/Character/999888/Stats/Activities/?mode=0&count=250&page=2";

    private static final String REPORT_URL = "/Platform/Destiny2/Stats/PostGameCarnageReport/1000000001/";

    @RegisterExtension
    static WireMockExtension www = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @RegisterExtension
    static WireMockExtension stats = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final BungieActivityClient client =
            new BungieActivityClient(www.baseUrl(), stats.baseUrl(), "test-api-key");

    @Test
    void historyRequestsOnePageWithTheUsersTokenAndMapsEveryField() {
        www.stubFor(get(urlEqualTo(HISTORY_URL)).willReturn(okJson(fixture("activity-history.json"))));

        ActivityHistoryPage page = fetchPage();

        www.verify(getRequestedFor(urlEqualTo(HISTORY_URL))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .withHeader("Authorization", equalTo("Bearer the-access-token")));
        assertThat(page.end()).isFalse();
        assertThat(page.activities()).hasSize(2);
        HistoryActivity first = page.activities().get(0);
        assertThat(first.activity()).isEqualTo(new ActivityDetails(
                "1000000003", Instant.parse("2026-01-03T12:00:00Z"),
                2032534090L, 2032534090L, 82, List.of(7, 82), false));
        assertThat(first.values()).containsKeys("kills", "deaths", "completionReason", "fireteamId");
        assertThat(first.values().get("kills")).isEqualByComparingTo("49");
        assertThat(first.values().get("fireteamId")).isEqualByComparingTo("-6000000000000000100");
    }

    @Test
    void historyKeepsUnknownStatsAndLeavesMissingOnesOut() {
        www.stubFor(get(anyUrl()).willReturn(okJson("""
                { "ErrorCode": 1, "Response": { "activities": [ {
                  "period": "2026-01-01T00:00:00Z",
                  "activityDetails": { "instanceId": "1", "mode": 5, "directorActivityHash": 4294967295 },
                  "values": {
                    "somethingNew": { "basic": { "value": 0.33333333333333331, "displayValue": "33%" } },
                    "noNumber": { "basic": { "displayValue": "?" } },
                    "noBasic": {}
                  } } ] } }
                """)));

        HistoryActivity item = fetchPage().activities().get(0);

        assertThat(item.values()).containsOnlyKeys("somethingNew");
        assertThat(item.values().get("somethingNew")).isEqualTo(new BigDecimal("0.33333333333333331"));
        assertThat(item.activity().directorActivityHash()).isEqualTo(4294967295L);
        assertThat(item.activity().referenceId()).isNull();
        assertThat(item.activity().modes()).isNull();
        assertThat(item.activity().isPrivate()).isNull();
    }

    @Test
    void historyWithNoActivitiesIsTheEnd() {
        www.stubFor(get(anyUrl()).willReturn(okJson("{ \"ErrorCode\": 1, \"Response\": {} }")));

        assertThat(fetchPage()).isEqualTo(new ActivityHistoryPage(List.of(), true));
    }

    @Test
    void historyWithEmptyActivitiesIsTheEnd() {
        www.stubFor(get(anyUrl())
                .willReturn(okJson("{ \"ErrorCode\": 1, \"Response\": { \"activities\": [] } }")));

        assertThat(fetchPage()).isEqualTo(new ActivityHistoryPage(List.of(), true));
    }

    @Test
    void historyWithoutAResponseThrows() {
        www.stubFor(get(anyUrl()).willReturn(okJson("{ \"ErrorCode\": 1 }")));

        assertBungieFailure(this::fetchPage, 200, 1, null);
    }

    @Test
    void historyWithAnErrorCodeThrows() {
        www.stubFor(get(anyUrl()).willReturn(okJson(
                "{ \"ErrorCode\": 1665, \"ThrottleSeconds\": 0, \"Response\": {} }")));

        assertBungieFailure(this::fetchPage, 200, 1665, 0);
    }

    @Test
    void historySkipsUnusableItemsAndReturnsTheRest() {
        www.stubFor(get(anyUrl()).willReturn(okJson("""
                { "ErrorCode": 1, "Response": { "activities": [
                  { "period": "2026-01-01T00:00:00Z",
                    "activityDetails": { "mode": 5, "directorActivityHash": 1 } },
                  { "activityDetails": { "instanceId": "2", "mode": 5, "directorActivityHash": 1 } },
                  { "period": "2026-01-01T00:00:00Z",
                    "activityDetails": { "instanceId": "3", "directorActivityHash": 1 } },
                  { "period": "2026-01-01T00:00:00Z",
                    "activityDetails": { "instanceId": "4", "mode": 5 } },
                  { "period": "2026-01-01T00:00:00Z" },
                  { "period": "2026-01-01T00:00:00Z",
                    "activityDetails": { "instanceId": "6", "mode": 5, "directorActivityHash": 1 } }
                ] } }
                """)));

        ActivityHistoryPage page = fetchPage();

        assertThat(page.activities()).extracting(item -> item.activity().instanceId()).containsExactly("6");
        assertThat(page.end()).isFalse();
    }

    @Test
    void historyWithEveryItemSkippedIsNotTheEnd() {
        www.stubFor(get(anyUrl())
                .willReturn(okJson("{ \"ErrorCode\": 1, \"Response\": { \"activities\": [ {} ] } }")));

        assertThat(fetchPage()).isEqualTo(new ActivityHistoryPage(List.of(), false));
    }

    @Test
    void reportIsRequestedFromTheStatsHostWithTheApiKeyAndNoToken() {
        stubReport(fixture("pgcr-solo.json"));

        client.fetchPostGameReport("1000000001");

        stats.verify(getRequestedFor(urlEqualTo(REPORT_URL))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .withoutHeader("Authorization"));
        assertThat(www.getAllServeEvents()).isEmpty();
    }

    @Test
    void reportMapsTheActivityAndEveryPlayerStatGroupAndWeapon() {
        stubReport(fixture("pgcr-pvp.json"));

        PostGameReport report = client.fetchPostGameReport("1000000001");

        assertThat(report.activity()).isEqualTo(new ActivityDetails(
                "1000000002", Instant.parse("2026-01-02T12:00:00Z"),
                2870733370L, 4242091248L, 43, List.of(5, 19, 43), false));
        assertThat(report.activityWasStartedFromBeginning()).isFalse();
        assertThat(report.players())
                .extracting(ReportParticipant::characterId, ReportParticipant::membershipId, ReportParticipant::membershipType,
                        ReportParticipant::displayName, ReportParticipant::standing)
                .containsExactly(
                        tuple("2305843009000000002", "4611686018000000002", 1, "GlobalName2", 0),
                        tuple("2305843009000000003", "4611686018000000003", 1, "GlobalName3", 0),
                        tuple("2305843009000000004", "4611686018000000004", 2, "GlobalName4", 1));
        ReportParticipant player = report.players().get(0);
        assertThat(player.values().get("kills")).isEqualByComparingTo("19");
        assertThat(player.values().get("efficiency")).isEqualByComparingTo("3.5");
        assertThat(player.values()).doesNotContainKey("weaponKillsSuper");
        assertThat(player.extendedValues().get("weaponKillsSuper")).isEqualByComparingTo("2");
        assertThat(player.extendedValues()).doesNotContainKey("kills");
        assertThat(player.weapons()).extracting(ReportWeapon::referenceId).containsExactly(1552443158L, 3836861464L);
        assertThat(player.weapons().get(0).values()).containsOnlyKeys(
                "uniqueWeaponKills", "uniqueWeaponPrecisionKills", "uniqueWeaponKillsPrecisionKills");
        assertThat(player.weapons().get(0).values().get("uniqueWeaponKills")).isEqualByComparingTo("9");
        assertThat(report.players())
                .extracting(p -> p.values().get("kills").intValueExact(),
                        p -> p.extendedValues().get("weaponKillsSuper").intValueExact())
                .containsExactly(tuple(19, 2), tuple(14, 1), tuple(9, 0));
        assertThat(report.players())
                .flatExtracting(ReportParticipant::weapons)
                .extracting(ReportWeapon::referenceId, w -> w.values().get("uniqueWeaponKills").intValueExact())
                .containsExactly(tuple(1552443158L, 9), tuple(3836861464L, 2), tuple(2873508409L, 12),
                        tuple(3203303472L, 4), tuple(3926987546L, 2));
    }

    @Test
    void reportKeepsA64BitFireteamIdExactly() {
        stubReport(fixture("pgcr-pvp.json"));

        ReportParticipant player = client.fetchPostGameReport("1000000001").players().get(0);

        assertThat(player.values().get("fireteamId").toBigIntegerExact()).isEqualTo("-2000000000000000100");
    }

    @Test
    void reportWithoutExtendedWeaponsHasNullWeapons() {
        stubReport(fixture("pgcr-no-weapons.json"));

        ReportParticipant player = client.fetchPostGameReport("1000000001").players().get(0);

        assertThat(player.weapons()).isNull();
        assertThat(player.extendedValues()).containsKey("weaponKillsSuper");
    }

    @Test
    void reportWithEmptyWeaponsAndMissingStatsKeepsThemDistinctFromZero() {
        stubReport(report("""
                "entries": [ { "extended": { "weapons": [] } } ]
                """));

        ReportParticipant player = client.fetchPostGameReport("1000000001").players().get(0);

        assertThat(player.weapons()).isEmpty();
        assertThat(player.values()).isEmpty();
        assertThat(player.extendedValues()).isEmpty();
        assertThat(player.standing()).isNull();
        assertThat(player.membershipId()).isNull();
        assertThat(player.displayName()).isNull();
    }

    @Test
    void reportTakesStandingFromTheTopLevelFieldOnly() {
        stubReport(report("""
                "entries": [ { "values": { "standing": { "basic": { "value": 1.0 } } } } ]
                """));

        assertThat(client.fetchPostGameReport("1000000001").players().get(0).standing()).isNull();
    }

    @Test
    void reportWithABlankGlobalNameUsesThePlatformName() {
        stubReport(report("""
                "entries": [ { "player": { "destinyUserInfo": {
                  "bungieGlobalDisplayName": " ", "displayName": "PlatformName" } } } ]
                """));

        assertThat(client.fetchPostGameReport("1000000001").players().get(0).displayName())
                .isEqualTo("PlatformName");
    }

    @Test
    void reportMissingARequiredFieldThrows() {
        String details = "\"instanceId\": \"1\", \"mode\": 5, \"directorActivityHash\": 1";
        String period = "\"period\": \"2026-01-01T00:00:00Z\", ";
        List<String> unusable = List.of(
                period + "\"entries\": [], \"activityDetails\": {\"mode\": 5, \"directorActivityHash\": 1}",
                period + "\"entries\": [], \"activityDetails\": {\"instanceId\": \"1\", \"directorActivityHash\": 1}",
                period + "\"entries\": [], \"activityDetails\": {\"instanceId\": \"1\", \"mode\": 5}",
                "\"entries\": [], \"activityDetails\": {" + details + "}",
                period + "\"activityDetails\": {" + details + "}");

        for (String response : unusable) {
            stubReport("{ \"ErrorCode\": 1, \"Response\": {" + response + "} }");

            assertBungieFailure(() -> client.fetchPostGameReport("1000000001"), 200, 1, null);
        }
    }

    @Test
    void reportWithoutAResponseThrows() {
        stubReport("{ \"ErrorCode\": 1 }");

        assertBungieFailure(() -> client.fetchPostGameReport("1000000001"), 200, 1, null);
    }

    @Test
    void aReportThatDoesNotExistThrowsWithStatusAndErrorCode() {
        stats.stubFor(get(anyUrl()).willReturn(jsonResponse(
                "{ \"ErrorCode\": 1653, \"ErrorStatus\": \"DestinyPGCRNotFound\", \"ThrottleSeconds\": 0 }", 404)));

        assertBungieFailure(() -> client.fetchPostGameReport("1000000001"), 404, 1653, 0);
    }

    @Test
    void aThrottledRequestThrowsWithTheThrottleTimeAndNeverTheToken() {
        www.stubFor(get(anyUrl()).willReturn(jsonResponse(
                "{ \"ErrorCode\": 36, \"ThrottleSeconds\": 7, \"Message\": \"the-access-token\" }", 429)));

        assertBungieFailure(this::fetchPage, 429, 36, 7);
        assertThatThrownBy(this::fetchPage).satisfies(e -> {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            assertThat(trace.toString()).doesNotContain("the-access-token");
        });
    }

    @Test
    void anHttpErrorWithoutAJsonBodyStillThrowsWithTheStatus() {
        stats.stubFor(get(anyUrl()).willReturn(aResponse()
                .withStatus(503).withHeader("Content-Type", "text/html").withBody("<html>down</html>")));

        assertBungieFailure(() -> client.fetchPostGameReport("1000000001"), 503, null, null);
    }

    @Test
    void anUnreadableSuccessfulReplyStillThrowsWithTheStatus() {
        stubReport("{ \"ErrorCode\": 1, \"Response\": ");

        assertBungieFailure(() -> client.fetchPostGameReport("1000000001"), 200, null, null);
    }

    private static void stubReport(String body) {
        stats.stubFor(get(urlEqualTo(REPORT_URL)).willReturn(okJson(body)));
    }

    /** A usable report around the given entries. */
    private static String report(String entries) {
        return """
                { "ErrorCode": 1, "Response": {
                  "period": "2026-01-01T00:00:00Z",
                  "activityDetails": { "instanceId": "1000000001", "mode": 5, "directorActivityHash": 1 },
                  %s } }
                """.formatted(entries);
    }

    private ActivityHistoryPage fetchPage() {
        return client.fetchActivityHistory(3, "222222", "999888", 2, "the-access-token");
    }

    private static void assertBungieFailure(Runnable call, Integer httpStatus, Integer errorCode,
            Integer throttleSeconds) {
        assertThatExceptionOfType(BungieApiException.class)
                .isThrownBy(call::run)
                .satisfies(e -> {
                    assertThat(e.httpStatus()).isEqualTo(httpStatus);
                    assertThat(e.errorCode()).isEqualTo(errorCode);
                    assertThat(e.throttleSeconds()).isEqualTo(throttleSeconds);
                });
    }

    private static String fixture(String name) {
        try (InputStream in = BungieActivityClientTest.class.getResourceAsStream("/bungie/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
