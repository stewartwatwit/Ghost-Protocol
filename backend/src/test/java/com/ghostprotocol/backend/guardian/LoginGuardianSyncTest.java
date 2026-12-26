package com.ghostprotocol.backend.guardian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ghostprotocol.backend.auth.BungieOAuthTokenRepository;
import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserRepository;
import com.ghostprotocol.backend.auth.UserStatus;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Predicate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login in, profile out: logs in through the real /callback (WireMock standing
 * in for bungie.net, real repositories on H2), then polls
 * GET /api/guardian/profile with that login's session until the background
 * Guardian sync shows up there.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class LoginGuardianSyncTest {

    private static final Duration TIME_LIMIT = Duration.ofSeconds(10);
    private static final int SLOW_BUNGIE_MILLIS = 2000;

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
    private UserRepository userRepository;

    @Autowired
    private BungieOAuthTokenRepository tokenRepository;

    @Autowired
    private LinkedDestinyAccountRepository accountRepository;

    @Autowired
    private CharacterRepository characterRepository;

    @Autowired
    private GuardianSyncRepository syncRepository;

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        syncRepository.deleteAll();
        characterRepository.deleteAll();
        accountRepository.deleteAll();
        tokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginFillsTheProfileWithAccountsAndCharacters() throws Exception {
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")));
        stubCharacters("steam-a", "hunter-a");

        Cookie session = logIn("10000001");

        JsonNode profile = awaitProfile(session, LoginGuardianSyncTest::hasFinished);
        assertThat(profile.at("/linkedAccounts/0/destinyMembershipId").asText()).isEqualTo("steam-a");
        assertThat(profile.at("/linkedAccounts/0/characters/0/destinyCharacterId").asText()).isEqualTo("hunter-a");
        assertThat(profile.at("/sync/status").asText()).isEqualTo("succeeded");
        assertThat(profile.at("/sync/startedAt").isTextual()).isTrue();
        assertThat(profile.at("/sync/finishedAt").isTextual()).isTrue();
    }

    @Test
    void loginSucceedsWhenBungieDestinyDataIsDownAndTheSyncIsReportedFailed() throws Exception {
        stubLinkedProfiles("10000001", aResponse().withStatus(500));

        Cookie session = logIn("10000001");

        JsonNode profile = awaitProfile(session, LoginGuardianSyncTest::hasFinished);
        assertThat(profile.at("/sync/status").asText()).isEqualTo("failed");
        assertThat(profile.at("/sync/finishedAt").isTextual()).isTrue();
        assertThat(profile.get("linkedAccounts")).isEmpty();
    }

    @Test
    void loginRespondsBeforeASlowSyncFinishesAndTheProfileShowsPendingMeanwhile() throws Exception {
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")).withFixedDelay(SLOW_BUNGIE_MILLIS));
        stubCharacters("steam-a", "hunter-a");

        Cookie session = logIn("10000001");

        JsonNode meanwhile = profileOf(session);
        assertThat(hasAccounts(meanwhile)).isFalse();
        assertThat(meanwhile.at("/sync/status").asText()).isEqualTo("pending");
        assertThat(meanwhile.at("/sync/startedAt").isTextual()).isTrue();
        assertThat(meanwhile.at("/sync/finishedAt").isNull()).isTrue();
        assertThat(awaitProfile(session, LoginGuardianSyncTest::hasFinished).at("/sync/status").asText())
                .isEqualTo("succeeded");
    }

    @Test
    void logInWithZeroLinkedAccountsIsReportedSucceededWithAnEmptyProfile() throws Exception {
        stubLinkedProfiles("10000001", okJson("{ \"ErrorCode\": 1, \"Response\": { \"profiles\": [] } }"));

        JsonNode profile = awaitProfile(logIn("10000001"), LoginGuardianSyncTest::hasFinished);

        assertThat(profile.at("/sync/status").asText()).isEqualTo("succeeded");
        assertThat(profile.get("linkedAccounts")).isEmpty();
    }

    @Test
    void aFailedSyncKeepsThePreviouslySavedGuardians() throws Exception {
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")));
        stubCharacters("steam-a", "hunter-a");
        awaitProfile(logIn("10000001"), LoginGuardianSyncTest::hasFinished);

        stubLinkedProfiles("10000001", aResponse().withStatus(500));
        JsonNode profile = awaitProfile(logIn("10000001"), p -> "failed".equals(p.at("/sync/status").asText()));

        assertThat(profile.at("/linkedAccounts/0/destinyMembershipId").asText()).isEqualTo("steam-a");
        assertThat(profile.at("/linkedAccounts/0/characters/0/destinyCharacterId").asText()).isEqualTo("hunter-a");
    }

    @Test
    void anAccountOwnedByAnotherUserFailsTheSyncWithoutChangingTheirData() throws Exception {
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")));
        stubCharacters("steam-a", "hunter-a");
        awaitProfile(logIn("10000001"), LoginGuardianSyncTest::hasFinished);

        stubLinkedProfiles("10000002", okJson(linkedProfiles("steam-a")));
        JsonNode other = awaitProfile(logIn("10000002"), LoginGuardianSyncTest::hasFinished);

        assertThat(other.at("/sync/status").asText()).isEqualTo("failed");
        assertThat(other.get("linkedAccounts")).isEmpty();
    }

    @Test
    void loggingInAgainWhileASyncIsPendingStartsNoSecondSync() throws Exception {
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")).withFixedDelay(SLOW_BUNGIE_MILLIS));
        stubCharacters("steam-a", "hunter-a");

        logIn("10000001");
        Cookie secondSession = logIn("10000001");

        assertThat(profileOf(secondSession).at("/sync/status").asText()).isEqualTo("pending");
        JsonNode profile = awaitProfile(secondSession, LoginGuardianSyncTest::hasFinished);
        assertThat(profile.at("/sync/status").asText()).isEqualTo("succeeded");
        wireMock.verify(1, linkedProfilesRequests());
    }

    @Test
    void loggingInWithAnOldPendingSyncStartsANewOne() throws Exception {
        User user = new User();
        user.setBungieMembershipId("10000001");
        user.setStatus(UserStatus.active);
        user = userRepository.save(user);
        GuardianSync interrupted = new GuardianSync();
        interrupted.setUserId(user.getId());
        interrupted.setStatus(GuardianSyncStatus.pending);
        interrupted.setStartedAt(Instant.now().minus(Duration.ofMinutes(6)));
        syncRepository.save(interrupted);
        stubLinkedProfiles("10000001", okJson(linkedProfiles("steam-a")));
        stubCharacters("steam-a", "hunter-a");

        JsonNode profile = awaitProfile(logIn("10000001"), LoginGuardianSyncTest::hasFinished);

        assertThat(profile.at("/sync/status").asText()).isEqualTo("succeeded");
        assertThat(profile.at("/linkedAccounts/0/destinyMembershipId").asText()).isEqualTo("steam-a");
    }

    @Test
    void aFailedLoginSavesNoSyncState() throws Exception {
        stubTokenExchange();
        wireMock.stubFor(WireMock.get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .willReturn(aResponse().withStatus(500)));

        callback(502);

        assertThat(syncRepository.count()).isZero();
    }

    @Test
    void failedLoginRequestsNoDestinyData() throws Exception {
        stubTokenExchange();
        wireMock.stubFor(WireMock.get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .willReturn(aResponse().withStatus(500)));

        callback(502);

        wireMock.verify(0, getRequestedFor(urlPathMatching("/Platform/Destiny2/.*")));
    }

    private static boolean hasAccounts(JsonNode profile) {
        return !profile.get("linkedAccounts").isEmpty();
    }

    private static boolean hasFinished(JsonNode profile) {
        String status = profile.at("/sync/status").asText();
        return status.equals("succeeded") || status.equals("failed");
    }

    private JsonNode awaitProfile(Cookie session, Predicate<JsonNode> condition) {
        return await().atMost(TIME_LIMIT).until(() -> profileOf(session), condition);
    }

    private JsonNode profileOf(Cookie session) throws Exception {
        String body = mockMvc.perform(get("/api/guardian/profile").cookie(session))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    /** Logs in as the given Bungie.net user and returns the authenticated session cookie. */
    private Cookie logIn(String bungieMembershipId) throws Exception {
        stubTokenExchange();
        wireMock.stubFor(WireMock.get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .willReturn(okJson("""
                        {
                          "Response": {
                            "bungieNetUser": { "membershipId": "%s", "displayName": "TestGuardian" }
                          }
                        }
                        """.formatted(bungieMembershipId))));
        return callback(200).getResponse().getCookie("SESSION");
    }

    private MvcResult callback(int expectedStatus) throws Exception {
        MvcResult start = mockMvc.perform(post("/api/auth/oauth/start")).andExpect(status().isOk()).andReturn();
        String authorizeUrl = objectMapper.readTree(start.getResponse().getContentAsString())
                .get("authorizeUrl").asText();
        String state = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
        return mockMvc.perform(get("/callback")
                        .cookie(start.getResponse().getCookie("SESSION"))
                        .param("code", "auth-code")
                        .param("state", state))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    private static void stubTokenExchange() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/platform/app/oauth/token/")).willReturn(okJson("""
                {
                  "access_token": "the-access-token",
                  "token_type": "Bearer",
                  "expires_in": 3600,
                  "refresh_token": "the-refresh-token",
                  "refresh_expires_in": 7776000
                }
                """)));
    }

    /** Only matches the access token that login stored, so a sync using any other token fails. */
    private static void stubLinkedProfiles(String bungieMembershipId, ResponseDefinitionBuilder response) {
        wireMock.stubFor(WireMock.get(urlEqualTo(
                        "/Platform/Destiny2/254/Profile/" + bungieMembershipId
                                + "/LinkedProfiles/?getAllMemberships=true"))
                .withHeader("Authorization", equalTo("Bearer the-access-token"))
                .willReturn(response));
    }

    private static RequestPatternBuilder linkedProfilesRequests() {
        return getRequestedFor(urlPathMatching("/Platform/Destiny2/254/Profile/.*/LinkedProfiles/"));
    }

    private static String linkedProfiles(String steamMembershipId) {
        return """
                {
                  "ErrorCode": 1,
                  "Response": {
                    "profiles": [
                      {
                        "membershipId": "%s",
                        "membershipType": 3,
                        "isCrossSavePrimary": true,
                        "isOverridden": false,
                        "crossSaveOverride": 3,
                        "applicableMembershipTypes": [3]
                      }
                    ]
                  }
                }
                """.formatted(steamMembershipId);
    }

    private static void stubCharacters(String steamMembershipId, String characterId) {
        stubProfile(steamMembershipId, """
                {
                  "data": {
                    "%1$s": {
                      "characterId": "%1$s",
                      "dateLastPlayed": "2026-11-30T20:00:00Z",
                      "minutesPlayedTotal": "12345",
                      "light": 2010,
                      "raceType": 0,
                      "classType": 1,
                      "genderType": 1,
                      "emblemPath": "/common/destiny2_content/icons/test.jpg"
                    }
                  }
                }
                """.formatted(characterId));
    }

    private static void stubProfile(String steamMembershipId, String charactersComponent) {
        wireMock.stubFor(WireMock.get(urlEqualTo(
                        "/Platform/Destiny2/3/Profile/" + steamMembershipId + "/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z",
                            "characters": %s
                          }
                        }
                        """.formatted(charactersComponent))));
    }
}
