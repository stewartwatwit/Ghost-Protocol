package com.ghostprotocol.backend.auth;

import com.ghostprotocol.backend.bungie.BungieInvalidGrantException;
import com.ghostprotocol.backend.bungie.BungieOAuthClient;
import com.ghostprotocol.backend.bungie.TokenResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Proactively refreshes each account's Bungie access token before it
 * expires, per SYSTEM_ARCHITECTURE.md's "scheduled refresh-ahead-of-expiry,
 * not lazy-on-401" decision. Single backend instance assumed — no
 * distributed locking (Current Spec M2 step 3).
 */
@Component
public class TokenRefreshJob {

    private static final Logger log = LoggerFactory.getLogger(TokenRefreshJob.class);

    /** ~20% of Bungie's ~60-minute access-token lifetime, per SYSTEM_ARCHITECTURE.md's "~80% of expiry" decision. */
    static final Duration REFRESH_AHEAD_BUFFER = Duration.ofMinutes(12);

    /** @Scheduled requires a compile-time constant, so this can't be expressed via Duration like REFRESH_AHEAD_BUFFER. */
    private static final long FIXED_RATE_MILLIS = 5 * 60 * 1000;

    private final BungieOAuthTokenRepository tokenRepository;
    private final BungieOAuthClient bungieOAuthClient;
    private final TokenEncryptionService tokenEncryptionService;

    public TokenRefreshJob(
            BungieOAuthTokenRepository tokenRepository,
            BungieOAuthClient bungieOAuthClient,
            TokenEncryptionService tokenEncryptionService) {
        this.tokenRepository = tokenRepository;
        this.bungieOAuthClient = bungieOAuthClient;
        this.tokenEncryptionService = tokenEncryptionService;
    }

    @Scheduled(fixedRate = FIXED_RATE_MILLIS)
    public void refreshTokensNearingExpiry() {
        Instant cutoff = Instant.now().plus(REFRESH_AHEAD_BUFFER);
        List<BungieOAuthToken> dueForRefresh =
                tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(cutoff);
        for (BungieOAuthToken token : dueForRefresh) {
            try {
                refreshOne(token);
            } catch (RuntimeException e) {
                log.error("Unexpected error refreshing token for userId={}", token.getUserId(), e);
            }
        }
    }

    private void refreshOne(BungieOAuthToken token) {
        if (token.getRefreshTokenExpiresAt() != null && token.getRefreshTokenExpiresAt().isBefore(Instant.now())) {
            flagNeedsReauth(token, "Refresh token already expired by stored expiry");
            return;
        }

        String refreshToken = tokenEncryptionService.decrypt(token.getRefreshTokenEncrypted());
        TokenResult result;
        try {
            result = bungieOAuthClient.refreshAccessToken(refreshToken);
        } catch (BungieInvalidGrantException e) {
            flagNeedsReauth(token, "Bungie rejected refresh token with invalid_grant");
            return;
        } catch (RuntimeException e) {
            log.warn("Transient failure refreshing token for userId={}, will retry next cycle", token.getUserId(), e);
            return;
        }

        int updated = tokenRepository.saveRefreshedTokens(
                token.getId(),
                token.getRefreshTokenEncrypted(),
                tokenEncryptionService.encrypt(result.accessToken()),
                tokenEncryptionService.encrypt(result.refreshToken()),
                Instant.now().plusSeconds(result.expiresInSeconds()),
                result.refreshExpiresInSeconds() == null
                        ? null
                        : Instant.now().plusSeconds(result.refreshExpiresInSeconds()),
                Instant.now());
        if (updated == 0) {
            logSkipped(token);
        }
    }

    private void flagNeedsReauth(BungieOAuthToken token, String reason) {
        int updated = tokenRepository.flagNeedsReauth(
                token.getId(), token.getRefreshTokenEncrypted(), Instant.now());
        if (updated == 0) {
            logSkipped(token);
            return;
        }
        log.info("{} for userId={}, flagged needs_reauth", reason, token.getUserId());
    }

    private void logSkipped(BungieOAuthToken token) {
        log.info("Token row changed since it was loaded for userId={}, skipping", token.getUserId());
    }
}
