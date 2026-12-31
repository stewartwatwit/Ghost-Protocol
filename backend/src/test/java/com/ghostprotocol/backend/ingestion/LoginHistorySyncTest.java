package com.ghostprotocol.backend.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ghostprotocol.backend.activity.Activity;
import com.ghostprotocol.backend.activity.ActivityParticipant;
import com.ghostprotocol.backend.activity.ActivityParticipantRepository;
import com.ghostprotocol.backend.activity.ActivityRepository;
import com.ghostprotocol.backend.auth.BungieOAuthTokenRepository;
import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserRepository;
import com.ghostprotocol.backend.auth.UserStatus;
import com.ghostprotocol.backend.guardian.Character;
import com.ghostprotocol.backend.guardian.CharacterRepository;
import com.ghostprotocol.backend.guardian.GuardianSyncRepository;
import com.ghostprotocol.backend.guardian.LinkedDestinyAccount;
import com.ghostprotocol.backend.guardian.LinkedDestinyAccountRepository;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Logs in through the real /callback (WireMock standing in for bungie.net,
 * real repositories on H2) with the history sync turned on, and waits for the
 * background work it starts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = "app.history-sync.enabled=true")
@AutoConfigureMockMvc
class LoginHistorySyncTest {

    private static final Duration TIME_LIMIT = Duration.ofSeconds(15);
    private static final int SLOW_HISTORY_MILLIS = 5000;

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier("applicationTaskExecutor")
    private ThreadPoolTaskExecutor applicationTaskExecutor;

    @Autowired
    private UserRepository users;

    @Autowired
    private BungieOAuthTokenRepository tokens;

    @Autowired
    private LinkedDestinyAccountRepository accounts;

    @Autowired
    private CharacterRepository characters;

    @Autowired
    private GuardianSyncRepository guardianSyncs;

    @Autowired
    private SyncCheckpointRepository checkpoints;

    @Autowired
    private ActivityRepository activities;

    @Autowired
    private ActivityParticipantRepository participants;

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        checkpoints.deleteAll();
        participants.deleteAll();
        activities.deleteAll();
        guardianSyncs.deleteAll();
        characters.deleteAll();
        accounts.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void aLoginSavesTheActivityHistory() throws Exception {
        stubGuardian("10000001", "steam-a", "hunter-a");
        stubHistory("steam-a", "hunter-a", 0, history("501"));
        stubHistory("steam-a", "hunter-a", 1, historyEnd());

        logIn("10000001");

        awaitHistorySynced("hunter-a");
        assertThat(activities.findAll()).extracting(Activity::getBungieInstanceId).containsExactly(501L);
        assertThat(participants.findAll()).extracting(ActivityParticipant::getCharacterId)
                .containsExactly(character("hunter-a").getId());
    }

    @Test
    void aFailedGuardianSyncStartsNoHistorySync() throws Exception {
        // A character from an earlier sync, so a history sync would have something to request.
        saveUserWithCharacter("10000001", "steam-a", "hunter-a");
        stubLinkedProfiles("10000001", aResponse().withStatus(500));

        Cookie session = logIn("10000001");

        awaitGuardianSync(session, "failed");
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
            wireMock.verify(0, getRequestedFor(urlPathMatching(".*/Stats/Activities/")));
            assertThat(checkpoints.count()).isZero();
        });
    }

    @Test
    void aSlowHistorySyncHoldsUpNeitherLoginNorGuardianSyncs() throws Exception {
        stubGuardian("10000001", "steam-a", "hunter-a");
        stubHistory("steam-a", "hunter-a", 0, history("501").withFixedDelay(SLOW_HISTORY_MILLIS));
        stubHistory("steam-a", "hunter-a", 1, historyEnd());

        Cookie session = logIn("10000001");

        awaitGuardianSync(session, "succeeded");
        await().atMost(TIME_LIMIT).until(() -> checkpoints.count() == 1);
        assertHistorySyncRunning("hunter-a");

        stubGuardian("10000002", "steam-b", "hunter-b");
        stubHistory("steam-b", "hunter-b", 0, historyEnd());
        awaitGuardianSync(logIn("10000002"), "succeeded");
        // The second history sync waits its turn: one thread, and not a Guardian sync's.
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).until(() -> checkpoints.count() == 1);
        assertHistorySyncRunning("hunter-a");

        // The executor Guardian syncs use is still the configured one.
        assertThat(applicationTaskExecutor.getCorePoolSize()).isEqualTo(2);
        assertThat(applicationTaskExecutor.getMaxPoolSize()).isEqualTo(2);
        assertThat(applicationTaskExecutor.getThreadPoolExecutor().getQueue().remainingCapacity()).isEqualTo(100);

        awaitHistorySynced("hunter-a");
        awaitHistorySynced("hunter-b");
    }

    private void assertHistorySyncRunning(String destinyCharacterId) {
        SyncCheckpoint checkpoint = checkpoints.findByCharacterId(character(destinyCharacterId).getId()).orElseThrow();
        assertThat(checkpoint.getStatus()).isEqualTo(SyncStatus.in_progress);
    }

    private void awaitHistorySynced(String destinyCharacterId) {
        await().atMost(TIME_LIMIT).untilAsserted(() -> assertThat(checkpoints
                .findByCharacterId(character(destinyCharacterId).getId()))
                .get().extracting(SyncCheckpoint::getStatus).isEqualTo(SyncStatus.idle));
    }

    private Character character(String destinyCharacterId) {
        return characters.findAll().stream()
                .filter(c -> c.getDestinyCharacterId().equals(destinyCharacterId))
                .findFirst().orElseThrow(() -> new AssertionError("no character " + destinyCharacterId));
    }

    private void saveUserWithCharacter(String bungieMembershipId, String steamMembershipId, String characterId) {
        User user = new User();
        user.setBungieMembershipId(bungieMembershipId);
        user.setStatus(UserStatus.active);
        LinkedDestinyAccount account = new LinkedDestinyAccount();
        account.setUserId(users.save(user).getId());
        account.setDestinyMembershipId(steamMembershipId);
        account.setMembershipType(3);
        account.setCrossSavePrimary(true);
        Character character = new Character();
        character.setLinkedDestinyAccountId(accounts.save(account).getId());
        character.setDestinyCharacterId(characterId);
        characters.save(character);
    }

    private void awaitGuardianSync(Cookie session, String expected) {
        await().atMost(TIME_LIMIT).untilAsserted(() -> {
            String body = mockMvc.perform(get("/api/guardian/profile").cookie(session))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(objectMapper.readTree(body).at("/sync/status").asText()).isEqualTo(expected);
        });
    }

    /** Logs in as the given Bungie.net user and returns the authenticated session cookie. */
    private Cookie logIn(String bungieMembershipId) throws Exception {
        wireMock.stubFor(WireMock.post(urlEqualTo("/platform/app/oauth/token/")).willReturn(okJson("""
                {
                  "access_token": "the-access-token",
                  "token_type": "Bearer",
                  "expires_in": 3600,
                  "refresh_token": "the-refresh-token",
                  "refresh_expires_in": 7776000
                }
                """)));
        wireMock.stubFor(WireMock.get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .willReturn(okJson("""
                        { "Response": { "bungieNetUser": { "membershipId": "%s", "displayName": "TestGuardian" } } }
                        """.formatted(bungieMembershipId))));
        MvcResult start = mockMvc.perform(post("/api/auth/oauth/start")).andExpect(status().isOk()).andReturn();
        String authorizeUrl = objectMapper.readTree(start.getResponse().getContentAsString())
                .get("authorizeUrl").asText();
        String state = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
        return mockMvc.perform(get("/callback")
                        .cookie(start.getResponse().getCookie("SESSION"))
                        .param("code", "auth-code")
                        .param("state", state))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("SESSION");
    }

    /** One linked account with one character. */
    private static void stubGuardian(String bungieMembershipId, String steamMembershipId, String characterId) {
        stubLinkedProfiles(bungieMembershipId, okJson("""
                {
                  "ErrorCode": 1,
                  "Response": {
                    "profiles": [
                      { "membershipId": "%s", "membershipType": 3, "isCrossSavePrimary": true,
                        "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                    ]
                  }
                }
                """.formatted(steamMembershipId)));
        wireMock.stubFor(WireMock.get(urlEqualTo(
                        "/Platform/Destiny2/3/Profile/" + steamMembershipId + "/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z",
                            "characters": { "data": { "%1$s": {
                              "characterId": "%1$s", "dateLastPlayed": "2026-11-30T20:00:00Z",
                              "minutesPlayedTotal": "12345", "light": 2010, "raceType": 0, "classType": 1,
                              "genderType": 1, "emblemPath": "/common/destiny2_content/icons/test.jpg"
                            } } }
                          }
                        }
                        """.formatted(characterId))));
    }

    private static void stubLinkedProfiles(String bungieMembershipId, ResponseDefinitionBuilder response) {
        wireMock.stubFor(WireMock.get(urlEqualTo(
                        "/Platform/Destiny2/254/Profile/" + bungieMembershipId
                                + "/LinkedProfiles/?getAllMemberships=true"))
                .willReturn(response));
    }

    private static void stubHistory(String steamMembershipId, String characterId, int page,
            ResponseDefinitionBuilder response) {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/Platform/Destiny2/3/Account/" + steamMembershipId
                        + "/Character/" + characterId + "/Stats/Activities/"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(response));
    }

    private static ResponseDefinitionBuilder history(String instanceId) {
        return okJson("""
                { "ErrorCode": 1, "Response": { "activities": [
                  { "period": "2026-12-01T00:00:00Z",
                    "activityDetails": { "instanceId": "%s", "mode": 5, "directorActivityHash": 11 },
                    "values": { "kills": { "basic": { "value": 1.0 } } } } ] } }
                """.formatted(instanceId));
    }

    private static ResponseDefinitionBuilder historyEnd() {
        return okJson("{ \"ErrorCode\": 1, \"Response\": {} }");
    }
}
