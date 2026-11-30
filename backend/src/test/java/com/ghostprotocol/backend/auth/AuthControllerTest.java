package com.ghostprotocol.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenEncryptionService tokenEncryptionService;

    @Autowired
    private ObjectMapper objectMapper;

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
        stubSuccessfulMembershipLookup("222222", "GuardianOne");

        when(userRepository.findByBungieMembershipId("222222")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", 1L);
            return user;
        });
        when(tokenRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(tokenRepository.save(any(BungieOAuthToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        MockHttpSession session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").session(session).param("code", "auth-code").param("state", capturedState))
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
        stubSuccessfulMembershipLookup("333333", "ReturningGuardian");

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

        MockHttpSession session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").session(session).param("code", "auth-code").param("state", capturedState))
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
        MockHttpSession session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").session(session).param("code", "auth-code").param("state", "not-the-real-state"))
                .andExpect(status().isBadRequest());

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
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

        MockHttpSession session = startOAuth();

        mockMvc.perform(MockMvcRequestBuilders.get("/callback").session(session).param("code", "auth-code").param("state", capturedState))
                .andExpect(status().isBadGateway());

        wireMock.verify(0, getRequestedFor(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/")));
    }

    private String capturedState;

    private MockHttpSession startOAuth() throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/oauth/start"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        capturedState = extractState(body.get("authorizeUrl").asText());
        return (MockHttpSession) result.getRequest().getSession();
    }

    private static String extractState(String authorizeUrl) {
        for (String param : authorizeUrl.split("\\?")[1].split("&")) {
            if (param.startsWith("state=")) {
                return param.substring("state=".length());
            }
        }
        throw new IllegalStateException("No state param in authorizeUrl: " + authorizeUrl);
    }

    private void stubSuccessfulTokenExchange(String accessToken, String refreshToken) {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .willReturn(okJson("""
                        {
                          "access_token": "%s",
                          "token_type": "Bearer",
                          "expires_in": 3600,
                          "refresh_token": "%s",
                          "refresh_expires_in": 7776000
                        }
                        """.formatted(accessToken, refreshToken))));
    }

    private void stubSuccessfulMembershipLookup(String membershipId, String displayName) {
        wireMock.stubFor(get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .willReturn(okJson("""
                        {
                          "Response": {
                            "bungieNetUser": {
                              "membershipId": "%s",
                              "displayName": "%s"
                            }
                          }
                        }
                        """.formatted(membershipId, displayName))));
    }
}
