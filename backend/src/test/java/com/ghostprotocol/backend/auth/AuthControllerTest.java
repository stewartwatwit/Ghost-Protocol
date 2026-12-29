package com.ghostprotocol.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ghostprotocol.backend.guardian.GuardianLoginSync;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;

import java.time.Instant;
import java.util.Optional;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the one pre-agreed seam (the controller's HTTP boundary) end to
 * end, per Current Spec's Testing Decisions: WireMock stands in for
 * bungie.net so the real bungie module client code runs for real, while
 * User/BungieOAuthToken repositories are Mockito mocks.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthControllerTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
        registry.add("bungie.oauth.read-timeout", () -> "2s");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenEncryptionService tokenEncryptionService;

    @Autowired
    private ObjectMapper objectMapper;

    /** Keeps the post-login Guardian sync out of these tests: the repositories here are mocks. */
    @MockBean
    private GuardianLoginSync guardianLoginSync;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private BungieOAuthTokenRepository tokenRepository;

    @BeforeEach
    void resetWireMock() {
        wireMock.resetAll();
    }

    @Test
    void newUserCompletesLoginAndIsPersistedWithEncryptedTokens() throws Exception {
        stubSuccessfulTokenExchange("fresh-access-token", "fresh-refresh-token");
        stubSuccessfulMembershipLookup("fresh-access-token", "222222", "GuardianOne");

        when(userRepository.findByBungieMembershipId("222222")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", 1L);
            return user;
        });
        when(tokenRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(tokenRepository.save(any(BungieOAuthToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("GuardianOne")));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();
        assertThat(savedUser.getBungieMembershipId()).isEqualTo("222222");
        assertThat(savedUser.getDisplayName()).isEqualTo("GuardianOne");
        assertThat(savedUser.getStatus()).isEqualTo(UserStatus.active);
        assertThat(savedUser.getLastLoginAt()).isNotNull();

        ArgumentCaptor<BungieOAuthToken> tokenCaptor = ArgumentCaptor.forClass(BungieOAuthToken.class);
        verify(tokenRepository).save(tokenCaptor.capture());
        BungieOAuthToken savedToken = tokenCaptor.getValue();
        assertThat(savedToken.getUserId()).isEqualTo(1L);
        assertThat(tokenEncryptionService.decrypt(savedToken.getAccessTokenEncrypted())).isEqualTo("fresh-access-token");
        assertThat(tokenEncryptionService.decrypt(savedToken.getRefreshTokenEncrypted())).isEqualTo("fresh-refresh-token");
        assertThat(savedToken.isNeedsReauth()).isFalse();
        assertThat(savedToken.getAccessTokenExpiresAt()).isAfter(Instant.now());
    }

    @Test
    void returningUserUpdatesExistingTokenRowAndClearsNeedsReauth() throws Exception {
        stubSuccessfulTokenExchange("new-access-token", "new-refresh-token");
        stubSuccessfulMembershipLookup("new-access-token", "333333", "ReturningGuardian");

        User existingUser = new User();
        ReflectionTestUtils.setField(existingUser, "id", 5L);
        existingUser.setBungieMembershipId("333333");
        existingUser.setDisplayName("OldDisplayName");
        existingUser.setStatus(UserStatus.active);

        BungieOAuthToken existingToken = new BungieOAuthToken();
        ReflectionTestUtils.setField(existingToken, "id", 10L);
        existingToken.setUserId(5L);
        existingToken.setNeedsReauth(true);

        when(userRepository.findByBungieMembershipId("333333")).thenReturn(Optional.of(existingUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(tokenRepository.findByUserId(5L)).thenReturn(Optional.of(existingToken));
        when(tokenRepository.save(any(BungieOAuthToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isOk());

        verify(userRepository, times(1)).save(any(User.class));
        ArgumentCaptor<BungieOAuthToken> tokenCaptor = ArgumentCaptor.forClass(BungieOAuthToken.class);
        verify(tokenRepository, times(1)).save(tokenCaptor.capture());
        BungieOAuthToken savedToken = tokenCaptor.getValue();
        assertThat(savedToken.getId()).isEqualTo(10L);
        assertThat(savedToken.isNeedsReauth()).isFalse();
        assertThat(tokenEncryptionService.decrypt(savedToken.getAccessTokenEncrypted())).isEqualTo("new-access-token");
    }

    @Test
    void stateMismatchIsRejected() throws Exception {
        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code").param("state", "not-the-real-state"))
                .andExpect(status().isBadRequest());

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
    }

    @Test
    void missingStateIsRejectedDuringLogin() throws Exception {
        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code"))
                .andExpect(status().isBadRequest());

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
    }

    @Test
    void missingStateIsRejectedWithNoLoginInProgress() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/callback").param("code", "auth-code"))
                .andExpect(status().isBadRequest());

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
    }

    @Test
    void stateCannotBeReusedAfterSuccessfulLogin() throws Exception {
        // Replay on the post-login session: the pre-login ID is dead, so it would be rejected regardless.
        Cookie authenticatedSession = completeLogin(startOAuth(), 14L, "101010", "ReplayGuardian", false);

        mockMvc.perform(MockMvcRequestBuilders.get("/callback")
                        .cookie(authenticatedSession).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isBadRequest());

        wireMock.verify(1, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
    }

    @Test
    void bungieErrorParamIsRejected() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/callback").param("error", "access_denied"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("access_denied")));

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
    }

    @Test
    void tokenExchangeHttpFailureReturnsBadGateway() throws Exception {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(aResponse().withStatus(401).withBody("{}")));

        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isBadGateway());

        wireMock.verify(0, getRequestedFor(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Timeout(8)
    void stalledBungieCallReturnsBadGatewayAndSavesNothing(boolean tokenExchangeStalls) throws Exception {
        stubSuccessfulTokenExchange("access-token", "refresh-token", tokenExchangeStalls ? 10_000 : 0);
        stubSuccessfulMembershipLookup(
                "access-token", "121212", "StalledGuardian", tokenExchangeStalls ? 0 : 10_000);

        Cookie session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").cookie(session).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isBadGateway());

        verify(userRepository, never()).save(any());
        verify(tokenRepository, never()).save(any());
    }

    @Test
    void oauthStartIssuesHttpOnlyLaxSessionCookie() throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/oauth/start"))
                .andExpect(status().isOk())
                .andReturn();

        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).startsWith("SESSION=").contains("Secure").contains("HttpOnly").contains("SameSite=Lax");
    }

    @Test
    void loginEstablishesSessionThatMeRecognises() throws Exception {
        Cookie preLoginSession = startOAuth();
        Cookie authenticatedSession = completeLogin(preLoginSession, 7L, "444444", "SessionGuardian", false);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me").cookie(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id": 7, "displayName": "SessionGuardian", "needsReauth": false}
                        """, true));
    }

    @Test
    void meReportsNeedsReauthFromTokenRow() throws Exception {
        Cookie authenticatedSession = completeLogin(startOAuth(), 8L, "555555", "StaleGuardian", true);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me").cookie(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id": 8, "needsReauth": true}
                        """));
    }

    @Test
    void loginRegeneratesSessionIdSoPreLoginIdIsNotAuthenticated() throws Exception {
        Cookie preLoginSession = startOAuth();
        Cookie authenticatedSession = completeLogin(preLoginSession, 9L, "666666", "FixationGuardian", false);

        assertThat(authenticatedSession.getValue()).isNotEqualTo(preLoginSession.getValue());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me").cookie(preLoginSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meWithoutSessionReturns401Json() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"error": "unauthorized"}
                        """, true));
    }

    @Test
    void protectedRouteWithoutSessionReturns401NotRedirect() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/some-protected-route"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().json("""
                        {"error": "unauthorized"}
                        """, true));
    }

    @Test
    void healthCheckStaysPublic() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void logoutInvalidatesSessionAndLeavesTokenRowAlone() throws Exception {
        Cookie authenticatedSession = completeLogin(startOAuth(), 11L, "777777", "LogoutGuardian", false);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me").cookie(authenticatedSession))
                .andExpect(status().isOk());
        clearInvocations(tokenRepository);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(authenticatedSession))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge("SESSION", 0));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me").cookie(authenticatedSession))
                .andExpect(status().isUnauthorized());
        verify(tokenRepository, never()).save(any());
        verify(tokenRepository, never()).delete(any());
        verify(tokenRepository, never()).deleteById(any());
    }

    @Test
    void logoutIsIdempotent() throws Exception {
        Cookie authenticatedSession = completeLogin(startOAuth(), 12L, "888888", "TwiceGuardian", false);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(authenticatedSession))
                .andExpect(status().isNoContent());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(authenticatedSession))
                .andExpect(status().isNoContent());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/logout"))
                .andExpect(status().isNoContent());
    }

    @Test
    void credentialedPreflightFromAllowedOriginIsAccepted() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.options("/api/auth/me")
                        .header("Origin", "https://localhost:5173")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    void credentialedRequestFromAllowedOriginCarriesCorsHeaders() throws Exception {
        Cookie authenticatedSession = completeLogin(startOAuth(), 13L, "999999", "CorsGuardian", false);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                        .header("Origin", "https://localhost:5173")
                        .cookie(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    void preflightFromOtherOriginIsRejected() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.options("/api/auth/me")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    private String capturedState;

    /** Completes the callback for a stubbed Bungie account and returns the post-login session cookie. */
    private Cookie completeLogin(Cookie preLoginSession, Long userId, String membershipId, String displayName, boolean needsReauth)
            throws Exception {
        stubSuccessfulTokenExchange("access-" + membershipId, "refresh-" + membershipId);
        stubSuccessfulMembershipLookup("access-" + membershipId, membershipId, displayName);
        when(userRepository.findByBungieMembershipId(membershipId)).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", userId);
            return user;
        });
        when(tokenRepository.findByUserId(userId)).thenReturn(Optional.empty());
        when(tokenRepository.save(any(BungieOAuthToken.class))).thenAnswer(invocation -> {
            BungieOAuthToken saved = invocation.getArgument(0);
            saved.setNeedsReauth(needsReauth);
            when(tokenRepository.findByUserId(userId)).thenReturn(Optional.of(saved));
            return saved;
        });

        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.get("/callback")
                        .cookie(preLoginSession).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isOk())
                .andReturn();
        Cookie sessionCookie = result.getResponse().getCookie("SESSION");
        assertThat(sessionCookie).isNotNull();
        return sessionCookie;
    }

    /** Starts the OAuth flow and returns the session cookie a browser would carry into the callback. */
    private Cookie startOAuth() throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/oauth/start"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        capturedState = extractState(body.get("authorizeUrl").asText());
        Cookie sessionCookie = result.getResponse().getCookie("SESSION");
        assertThat(sessionCookie).isNotNull();
        return sessionCookie;
    }

    private static String extractState(String authorizeUrl) {
        for (String param : authorizeUrl.split("\\?")[1].split("&")) {
            if (param.startsWith("state=")) {
                return param.substring("state=".length());
            }
        }
        throw new IllegalStateException("No state param in authorizeUrl: " + authorizeUrl);
    }

    /** Only answers the code exchange Bungie would accept; anything else gets a 404 and fails the login. */
    private void stubSuccessfulTokenExchange(String accessToken, String refreshToken) {
        stubSuccessfulTokenExchange(accessToken, refreshToken, 0);
    }

    private void stubSuccessfulTokenExchange(String accessToken, String refreshToken, int delayMillis) {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                // base64 of test-client-id:test-client-secret; withBasicAuth would ignore its letter case.
                .withHeader("Authorization", equalTo("Basic dGVzdC1jbGllbnQtaWQ6dGVzdC1jbGllbnQtc2VjcmV0"))
                .withFormParam("grant_type", equalTo("authorization_code"))
                .withFormParam("code", equalTo("auth-code"))
                .willReturn(okJson("""
                        {
                          "access_token": "%s",
                          "token_type": "Bearer",
                          "expires_in": 3600,
                          "refresh_token": "%s",
                          "refresh_expires_in": 7776000
                        }
                        """.formatted(accessToken, refreshToken)).withFixedDelay(delayMillis)));
    }

    /** Only answers a lookup made with the access token the code exchange just issued. */
    private void stubSuccessfulMembershipLookup(String accessToken, String membershipId, String displayName) {
        stubSuccessfulMembershipLookup(accessToken, membershipId, displayName, 0);
    }

    private void stubSuccessfulMembershipLookup(
            String accessToken, String membershipId, String displayName, int delayMillis) {
        wireMock.stubFor(get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .withHeader("Authorization", equalTo("Bearer " + accessToken))
                .willReturn(okJson("""
                        {
                          "Response": {
                            "bungieNetUser": {
                              "membershipId": "%s",
                              "displayName": "%s"
                            }
                          }
                        }
                        """.formatted(membershipId, displayName)).withFixedDelay(delayMillis)));
    }
}
