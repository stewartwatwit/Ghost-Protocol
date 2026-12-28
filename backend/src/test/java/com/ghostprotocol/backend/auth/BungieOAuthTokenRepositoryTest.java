package com.ghostprotocol.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the repository's queries against a real database technology boundary
 * (H2 in Postgres-compatible mode, per the test classpath's application.yml)
 * per Current Spec's Testing Decisions — first precedent in this repo for a
 * @DataJpaTest.
 */
@DataJpaTest
class BungieOAuthTokenRepositoryTest {

    @Autowired
    private BungieOAuthTokenRepository tokenRepository;

    @Autowired
    private TestEntityManager entityManager;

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

    @Test
    void flagNeedsReauthWithAStaleRefreshTokenChangesNothing() {
        BungieOAuthToken before = storedToken(false);

        int updated = tokenRepository.flagNeedsReauth(before.getId(), new byte[] {9}, Instant.now());

        assertThat(updated).isZero();
        assertThat(reload(before)).usingRecursiveComparison().isEqualTo(before);
    }

    @Test
    void flagNeedsReauthWithTheStoredRefreshTokenFlagsTheRowAndKeepsItsTokens() {
        BungieOAuthToken before = storedToken(false);
        Instant now = Instant.now().plus(1, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);

        int updated = tokenRepository.flagNeedsReauth(before.getId(), new byte[] {2}, now);

        assertThat(updated).isEqualTo(1);
        BungieOAuthToken after = reload(before);
        assertThat(after.isNeedsReauth()).isTrue();
        assertThat(after.getAccessTokenEncrypted()).containsExactly(1);
        assertThat(after.getRefreshTokenEncrypted()).containsExactly(2);
        assertThat(ReflectionTestUtils.getField(after, "updatedAt")).isEqualTo(now);
    }

    @Test
    void saveRefreshedTokensWithAStaleRefreshTokenChangesNothing() {
        BungieOAuthToken before = storedToken(false);

        int updated = tokenRepository.saveRefreshedTokens(before.getId(), new byte[] {9},
                new byte[] {3}, new byte[] {4}, Instant.now(), Instant.now(), Instant.now());

        assertThat(updated).isZero();
        assertThat(reload(before)).usingRecursiveComparison().isEqualTo(before);
    }

    @Test
    void saveRefreshedTokensWithTheStoredRefreshTokenReplacesTheTokensAndClearsTheFlag() {
        BungieOAuthToken before = storedToken(true);
        Instant now = Instant.now().plus(1, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        Instant accessExpiry = now.plus(1, ChronoUnit.HOURS);
        Instant refreshExpiry = now.plus(90, ChronoUnit.DAYS);

        int updated = tokenRepository.saveRefreshedTokens(before.getId(), new byte[] {2},
                new byte[] {3}, new byte[] {4}, accessExpiry, refreshExpiry, now);

        assertThat(updated).isEqualTo(1);
        BungieOAuthToken after = reload(before);
        assertThat(after.isNeedsReauth()).isFalse();
        assertThat(after.getAccessTokenEncrypted()).containsExactly(3);
        assertThat(after.getRefreshTokenEncrypted()).containsExactly(4);
        assertThat(after.getAccessTokenExpiresAt()).isEqualTo(accessExpiry);
        assertThat(after.getRefreshTokenExpiresAt()).isEqualTo(refreshExpiry);
        assertThat(ReflectionTestUtils.getField(after, "updatedAt")).isEqualTo(now);
    }

    /** A saved row, read back so that comparisons use the database's timestamp precision. */
    private BungieOAuthToken storedToken(boolean needsReauth) {
        BungieOAuthToken token = tokenRepository.save(tokenWithExpiry(5L, Instant.now(), needsReauth));
        tokenRepository.flush();
        return reload(token);
    }

    /** Update queries bypass the persistence context, so drop it to read what the database holds. */
    private BungieOAuthToken reload(BungieOAuthToken token) {
        entityManager.clear();
        return tokenRepository.findById(token.getId()).orElseThrow();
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
