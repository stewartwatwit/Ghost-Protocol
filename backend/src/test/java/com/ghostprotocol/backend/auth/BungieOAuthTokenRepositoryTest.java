package com.ghostprotocol.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the new scan query against a real database technology boundary
 * (H2 in Postgres-compatible mode, per the test classpath's application.yml)
 * per Current Spec's Testing Decisions — first precedent in this repo for a
 * @DataJpaTest.
 */
@DataJpaTest
class BungieOAuthTokenRepositoryTest {

    @Autowired
    private BungieOAuthTokenRepository tokenRepository;

    @Test
    void returnsOnlyUnflaggedRowsWithinTheRefreshBuffer() {
        Instant now = Instant.now();
        Instant cutoff = now.plus(TokenRefreshJob.REFRESH_AHEAD_BUFFER);

        BungieOAuthToken dueSoon = tokenWithExpiry(1L, now.plus(5, ChronoUnit.MINUTES), false);
        BungieOAuthToken alreadyExpired = tokenWithExpiry(2L, now.minus(1, ChronoUnit.MINUTES), false);
        BungieOAuthToken notYetDue = tokenWithExpiry(3L, now.plus(30, ChronoUnit.MINUTES), false);
        BungieOAuthToken flaggedButOtherwiseDue = tokenWithExpiry(4L, now.plus(1, ChronoUnit.MINUTES), true);

        tokenRepository.saveAll(List.of(dueSoon, alreadyExpired, notYetDue, flaggedButOtherwiseDue));

        List<BungieOAuthToken> result =
                tokenRepository.findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(cutoff);

        assertThat(result).extracting(BungieOAuthToken::getUserId).containsExactlyInAnyOrder(1L, 2L);
    }

    private static BungieOAuthToken tokenWithExpiry(Long userId, Instant accessTokenExpiresAt, boolean needsReauth) {
        BungieOAuthToken token = new BungieOAuthToken();
        token.setUserId(userId);
        token.setAccessTokenEncrypted(new byte[] {1});
        token.setRefreshTokenEncrypted(new byte[] {2});
        token.setAccessTokenExpiresAt(accessTokenExpiresAt);
        token.setNeedsReauth(needsReauth);
        return token;
    }
}
