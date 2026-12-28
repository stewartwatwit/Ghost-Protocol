package com.ghostprotocol.backend.auth;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drives the scheduled job's entry method directly (no waiting on the real
 * timer, which is off in tests via app.scheduling.enabled=false) with
 * WireMock standing in for bungie.net so the real BungieOAuthClient call
 * executes for real, mirroring AuthControllerTest's seam per Current Spec's
 * Testing Decisions.
 */
@SpringBootTest
class TokenRefreshJobTest {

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
    private TokenRefreshJob tokenRefreshJob;

    @Autowired
    private TokenEncryptionService tokenEncryptionService;

    @MockBean
    private BungieOAuthTokenRepository tokenRepository;

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        when(tokenRepository.flagNeedsReauth(any(), any(), any())).thenReturn(1);
        when(tokenRepository.saveRefreshedTokens(any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
    }

    @Test
    void successfulRefreshPersistsNewTokensAndClearsFlag() {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .willReturn(okJson("""
                        {
                          "access_token": "new-access-token",
                          "token_type": "Bearer",
                          "expires_in": 3600,
                          "refresh_token": "new-refresh-token",
                          "refresh_expires_in": 7776000
                        }
                        """)));

        BungieOAuthToken token = existingToken(1L, "old-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        ArgumentCaptor<byte[]> accessToken = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<byte[]> refreshToken = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<Instant> accessTokenExpiresAt = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> refreshTokenExpiresAt = ArgumentCaptor.forClass(Instant.class);
        verify(tokenRepository).saveRefreshedTokens(eq(1L), eq(token.getRefreshTokenEncrypted()),
                accessToken.capture(), refreshToken.capture(), accessTokenExpiresAt.capture(),
                refreshTokenExpiresAt.capture(), any());
        assertThat(tokenEncryptionService.decrypt(accessToken.getValue())).isEqualTo("new-access-token");
        assertThat(tokenEncryptionService.decrypt(refreshToken.getValue())).isEqualTo("new-refresh-token");
        assertThat(accessTokenExpiresAt.getValue()).isAfter(Instant.now());
        assertThat(refreshTokenExpiresAt.getValue()).isAfter(Instant.now().plus(89, ChronoUnit.DAYS));
        verify(tokenRepository, never()).flagNeedsReauth(any(), any(), any());
    }

    @Test
    void refreshSendsRefreshTokenGrantWithDecryptedTokenAndBasicAuth() {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(okJson("""
                        {
                          "access_token": "new-access-token",
                          "token_type": "Bearer",
                          "expires_in": 3600,
                          "refresh_token": "new-refresh-token",
                          "refresh_expires_in": 7776000
                        }
                        """)));

        BungieOAuthToken token = existingToken(5L, "stored-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        String expectedBasicAuth = "Basic " + Base64.getEncoder().encodeToString(
                "test-client-id:test-client-secret".getBytes(StandardCharsets.UTF_8));
        wireMock.verify(postRequestedFor(urlEqualTo("/platform/app/oauth/token/"))
                .withHeader("Authorization", equalTo(expectedBasicAuth))
                .withRequestBody(equalTo("grant_type=refresh_token&refresh_token=stored-refresh-token")));
    }

    @Test
    void undecryptableTokenDoesNotStopTheRestOfTheBatch() {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(okJson("""
                        {
                          "access_token": "new-access-token",
                          "token_type": "Bearer",
                          "expires_in": 3600,
                          "refresh_token": "new-refresh-token",
                          "refresh_expires_in": 7776000
                        }
                        """)));

        BungieOAuthToken corrupt = existingToken(6L, "unused",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        corrupt.setRefreshTokenEncrypted(new byte[] {1, 2, 3});
        BungieOAuthToken good = existingToken(7L, "good-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(corrupt, good));

        tokenRefreshJob.refreshTokensNearingExpiry();

        ArgumentCaptor<byte[]> accessToken = ArgumentCaptor.forClass(byte[].class);
        verify(tokenRepository).saveRefreshedTokens(
                eq(7L), eq(good.getRefreshTokenEncrypted()), accessToken.capture(), any(), any(), any(), any());
        verify(tokenRepository, times(1)).saveRefreshedTokens(any(), any(), any(), any(), any(), any(), any());
        assertThat(tokenEncryptionService.decrypt(accessToken.getValue())).isEqualTo("new-access-token");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401})
    void clientErrorOtherThanInvalidGrantLeavesRowUnsavedAndUnflagged(int status) {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(aResponse().withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_client\"}")));

        BungieOAuthToken token = existingToken(8L, "still-good-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        verifyNoWrites();
    }

    @Test
    void invalidGrantFlagsNeedsReauthAndKeepsExistingTokens() {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(aResponse().withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"refresh token expired\"}")));

        BungieOAuthToken token = existingToken(2L, "dead-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        verify(tokenRepository).flagNeedsReauth(eq(2L), eq(token.getRefreshTokenEncrypted()), any());
        verify(tokenRepository, never()).saveRefreshedTokens(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @Timeout(8)
    void stalledRefreshLeavesRowUntouchedAndTheNextUserIsStillRefreshed() {
        String newTokens = """
                {
                  "access_token": "new-access-token",
                  "token_type": "Bearer",
                  "expires_in": 3600,
                  "refresh_token": "new-refresh-token",
                  "refresh_expires_in": 7776000
                }
                """;
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .withRequestBody(containing("stalled-refresh-token"))
                .willReturn(okJson(newTokens).withFixedDelay(10_000)));
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .withRequestBody(containing("good-refresh-token"))
                .willReturn(okJson(newTokens)));

        BungieOAuthToken stalled = existingToken(9L, "stalled-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        BungieOAuthToken good = existingToken(10L, "good-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(stalled, good));

        tokenRefreshJob.refreshTokensNearingExpiry();

        ArgumentCaptor<byte[]> accessToken = ArgumentCaptor.forClass(byte[].class);
        verify(tokenRepository).saveRefreshedTokens(eq(10L), eq(good.getRefreshTokenEncrypted()),
                accessToken.capture(), any(), any(), any(), any());
        verify(tokenRepository, times(1)).saveRefreshedTokens(any(), any(), any(), any(), any(), any(), any());
        verify(tokenRepository, never()).flagNeedsReauth(any(), any(), any());
        assertThat(tokenEncryptionService.decrypt(accessToken.getValue())).isEqualTo("new-access-token");
    }

    @Test
    void transientFailureLeavesRowUntouched() {
        wireMock.stubFor(post(urlEqualTo("/platform/app/oauth/token/"))
                .willReturn(aResponse().withStatus(503)));

        BungieOAuthToken token = existingToken(3L, "still-good-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), null, false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        verifyNoWrites();
    }

    @Test
    void preExpiredRefreshTokenFlagsWithoutAnHttpCall() {
        BungieOAuthToken token = existingToken(4L, "already-dead-refresh-token",
                Instant.now().plus(5, ChronoUnit.MINUTES), Instant.now().minus(1, ChronoUnit.MINUTES), false);
        when(tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(any()))
                .thenReturn(List.of(token));

        tokenRefreshJob.refreshTokensNearingExpiry();

        wireMock.verify(0, postRequestedFor(urlEqualTo("/platform/app/oauth/token/")));
        verify(tokenRepository).flagNeedsReauth(eq(4L), eq(token.getRefreshTokenEncrypted()), any());
    }

    private void verifyNoWrites() {
        verify(tokenRepository, never()).flagNeedsReauth(any(), any(), any());
        verify(tokenRepository, never()).saveRefreshedTokens(any(), any(), any(), any(), any(), any(), any());
    }

    private BungieOAuthToken existingToken(
            Long userId, String refreshToken, Instant accessTokenExpiresAt, Instant refreshTokenExpiresAt,
            boolean needsReauth) {
        BungieOAuthToken token = new BungieOAuthToken();
        ReflectionTestUtils.setField(token, "id", userId);
        token.setUserId(userId);
        token.setAccessTokenEncrypted(tokenEncryptionService.encrypt("old-access-token"));
        token.setRefreshTokenEncrypted(tokenEncryptionService.encrypt(refreshToken));
        token.setAccessTokenExpiresAt(accessTokenExpiresAt);
        token.setRefreshTokenExpiresAt(refreshTokenExpiresAt);
        token.setNeedsReauth(needsReauth);
        return token;
    }
}
