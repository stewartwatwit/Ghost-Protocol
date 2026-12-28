package com.ghostprotocol.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BungieOAuthTokenRepository extends JpaRepository<BungieOAuthToken, Long> {

    Optional<BungieOAuthToken> findByUserId(Long userId);

    /** Rows due for the refresh-ahead-of-expiry job: not already flagged, and within the refresh buffer of expiry. */
    List<BungieOAuthToken> findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(Instant cutoff);

    /**
     * Flags a row for re-login, only if it still holds the refresh token that was loaded, so a
     * login that happened since wins. Returns the number of rows updated (0 or 1).
     */
    @Transactional
    @Modifying
    @Query("""
            update BungieOAuthToken t
            set t.needsReauth = true, t.updatedAt = :now
            where t.id = :id and t.refreshTokenEncrypted = :loadedRefreshToken
            """)
    int flagNeedsReauth(
            @Param("id") Long id,
            @Param("loadedRefreshToken") byte[] loadedRefreshToken,
            @Param("now") Instant now);

    /** Saves the result of a refresh, with the same condition and return value as {@link #flagNeedsReauth}. */
    @Transactional
    @Modifying
    @Query("""
            update BungieOAuthToken t
            set t.accessTokenEncrypted = :accessToken,
                t.refreshTokenEncrypted = :refreshToken,
                t.accessTokenExpiresAt = :accessTokenExpiresAt,
                t.refreshTokenExpiresAt = :refreshTokenExpiresAt,
                t.needsReauth = false,
                t.updatedAt = :now
            where t.id = :id and t.refreshTokenEncrypted = :loadedRefreshToken
            """)
    int saveRefreshedTokens(
            @Param("id") Long id,
            @Param("loadedRefreshToken") byte[] loadedRefreshToken,
            @Param("accessToken") byte[] accessToken,
            @Param("refreshToken") byte[] refreshToken,
            @Param("accessTokenExpiresAt") Instant accessTokenExpiresAt,
            @Param("refreshTokenExpiresAt") Instant refreshTokenExpiresAt,
            @Param("now") Instant now);
}
