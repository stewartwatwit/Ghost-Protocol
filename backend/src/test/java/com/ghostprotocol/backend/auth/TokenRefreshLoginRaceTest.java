package com.ghostprotocol.backend.auth;

import com.ghostprotocol.backend.bungie.BungieOAuthClient;
import com.ghostprotocol.backend.guardian.GuardianLoginSync;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/**
 * A login and the refresh job touching the same row, with real repositories on
 * H2 and WireMock for Bungie. The order of events is fixed by running one side
 * from inside a call the other side makes, so no test depends on timing.
 */
@SpringBootTest
class TokenRefreshLoginRaceTest {

    private static final String TOKEN_URL = "/platform/app/oauth/token/";

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
    }

    @Autowired
    private TokenRefreshJob tokenRefreshJob;

    @Autowired
    private OAuthLoginService loginService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BungieOAuthTokenRepository tokenRepository;

    @SpyBean
    private BungieOAuthClient bungieOAuthClient;

    @SpyBean
    private TokenEncryptionService tokenEncryptionService;

    /** Keeps login from starting a background Guardian sync, which these tests don't cover. */
    @MockBean
    private GuardianLoginSync guardianLoginSync;

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        deleteRows();
        wireMock.stubFor(post(urlEqualTo(TOKEN_URL))
                .withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(tokens("login")));
    }

    @AfterEach
    void deleteRows() {
        tokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void loginDuringARefreshKeepsItsOwnTokens(boolean refreshAccepted) {
        stubRefresh(refreshAccepted);
        stubMembership("member-a");
        Long userId = dueUser("member-a");
        doAnswer(invocation -> {
            loginService.completeLogin("auth-code");
            return invocation.callRealMethod();
        }).when(bungieOAuthClient).refreshAccessToken(any());

        tokenRefreshJob.refreshTokensNearingExpiry();

        wireMock.verify(1, postRequestedFor(urlEqualTo(TOKEN_URL))
                .withRequestBody(containing("refresh_token=member-a-refresh-token")));
        assertHoldsLoginTokens(userId);
    }

    @Test
    void aSkippedRowDoesNotStopTheRestOfTheBatch() {
        stubRefresh(true);
        Long userA = dueUser("member-a");
        Long userB = dueUser("member-b");
        // Whichever row the job takes first has its user log in during the call.
        List<Long> loggedIn = new ArrayList<>();
        doAnswer(invocation -> {
            if (loggedIn.isEmpty()) {
                String member = invocation.<String>getArgument(0).replace("-refresh-token", "");
                stubMembership(member);
                loggedIn.add(loginService.completeLogin("auth-code").getId());
            }
            return invocation.callRealMethod();
        }).when(bungieOAuthClient).refreshAccessToken(any());

        tokenRefreshJob.refreshTokensNearingExpiry();

        assertThat(loggedIn).hasSize(1);
        Long skipped = loggedIn.get(0);
        assertHoldsLoginTokens(skipped);
        BungieOAuthToken other = row(skipped.equals(userA) ? userB : userA);
        assertThat(tokenEncryptionService.decrypt(other.getAccessTokenEncrypted())).isEqualTo("job-access-token");
        assertThat(tokenEncryptionService.decrypt(other.getRefreshTokenEncrypted())).isEqualTo("job-refresh-token");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void loginSucceedsWhenTheJobSavesTheRowFirst(boolean refreshAccepted) {
        stubRefresh(refreshAccepted);
        stubMembership("member-a");
        Long userId = dueUser("member-a");
        List<BungieOAuthToken> savedByJob = new ArrayList<>();
        // Login encrypts after reading the token row and before saving it. The job runs on
        // another thread, so it commits outside login's transaction.
        doAnswer(invocation -> {
            savedByJob.add(CompletableFuture.runAsync(tokenRefreshJob::refreshTokensNearingExpiry)
                    .thenApply(done -> row(userId))
                    .get(10, TimeUnit.SECONDS));
            return invocation.callRealMethod();
        }).when(tokenEncryptionService).encrypt(eq("login-access-token"));

        loginService.completeLogin("auth-code");

        assertThat(savedByJob).singleElement().satisfies(saved -> {
            if (refreshAccepted) {
                assertThat(tokenEncryptionService.decrypt(saved.getRefreshTokenEncrypted()))
                        .isEqualTo("job-refresh-token");
            } else {
                assertThat(saved.isNeedsReauth()).isTrue();
            }
        });
        assertHoldsLoginTokens(userId);
    }

    private Long dueUser(String membershipId) {
        User user = new User();
        user.setBungieMembershipId(membershipId);
        user.setStatus(UserStatus.active);
        Long userId = userRepository.save(user).getId();

        BungieOAuthToken token = new BungieOAuthToken();
        token.setUserId(userId);
        token.setAccessTokenEncrypted(tokenEncryptionService.encrypt("old-access-token"));
        token.setRefreshTokenEncrypted(tokenEncryptionService.encrypt(membershipId + "-refresh-token"));
        token.setAccessTokenExpiresAt(Instant.now().plus(5, ChronoUnit.MINUTES));
        tokenRepository.save(token);
        return userId;
    }

    private BungieOAuthToken row(Long userId) {
        return tokenRepository.findByUserId(userId).orElseThrow();
    }

    private void assertHoldsLoginTokens(Long userId) {
        BungieOAuthToken token = row(userId);
        assertThat(tokenEncryptionService.decrypt(token.getAccessTokenEncrypted())).isEqualTo("login-access-token");
        assertThat(tokenEncryptionService.decrypt(token.getRefreshTokenEncrypted())).isEqualTo("login-refresh-token");
        assertThat(token.isNeedsReauth()).isFalse();
    }

    private static void stubRefresh(boolean accepted) {
        wireMock.stubFor(post(urlEqualTo(TOKEN_URL))
                .withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(accepted
                        ? tokens("job")
                        : aResponse().withStatus(400)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"error\":\"invalid_grant\"}")));
    }

    private static ResponseDefinitionBuilder tokens(String prefix) {
        return okJson("""
                {
                  "access_token": "%1$s-access-token",
                  "token_type": "Bearer",
                  "expires_in": 3600,
                  "refresh_token": "%1$s-refresh-token",
                  "refresh_expires_in": 7776000
                }
                """.formatted(prefix));
    }

    private static void stubMembership(String membershipId) {
        wireMock.stubFor(get(urlEqualTo("/Platform/User/GetMembershipsForCurrentUser/"))
                .willReturn(okJson("""
                        {
                          "Response": {
                            "bungieNetUser": { "membershipId": "%s", "displayName": "TestGuardian" }
                          }
                        }
                        """.formatted(membershipId))));
    }
}
