package com.ghostprotocol.backend.bungie;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the client against real Bungie. Off unless BUNGIE_LIVE_TEST=true,
 * and needs BUNGIE_API_KEY, BUNGIE_ACCESS_TOKEN, BUNGIE_MEMBERSHIP_TYPE,
 * BUNGIE_MEMBERSHIP_ID and BUNGIE_CHARACTER_ID. Prints counts only.
 */
@EnabledIfEnvironmentVariable(named = "BUNGIE_LIVE_TEST", matches = "true")
class BungieActivityClientLiveTest {

    @Test
    void fetchesOneHistoryPageAndThenOneReportFromIt() {
        BungieActivityClient client = new BungieActivityClient(
                "https://www.bungie.net", "https://stats.bungie.net", env("BUNGIE_API_KEY"));

        ActivityHistoryPage page = client.fetchActivityHistory(
                Integer.parseInt(env("BUNGIE_MEMBERSHIP_TYPE")), env("BUNGIE_MEMBERSHIP_ID"),
                env("BUNGIE_CHARACTER_ID"), 0, env("BUNGIE_ACCESS_TOKEN"));
        System.out.println("History items: " + page.activities().size() + ", end: " + page.end());
        assertThat(page.activities().size()).isPositive();

        PostGameReport report = client.fetchPostGameReport(page.activities().get(0).activity().instanceId());
        long weapons = report.players().stream()
                .filter(player -> player.weapons() != null)
                .mapToLong(player -> player.weapons().size())
                .sum();
        System.out.println("Report players: " + report.players().size() + ", weapons: " + weapons);
        assertThat(report.players().size()).isPositive();
    }

    private static String env(String name) {
        String value = System.getenv(name);
        assertThat(value != null && !value.isBlank()).as("environment variable %s is set", name).isTrue();
        return value;
    }
}
