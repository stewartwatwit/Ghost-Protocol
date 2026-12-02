package com.ghostprotocol.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BungieOAuthTokenRepository extends JpaRepository<BungieOAuthToken, Long> {

    Optional<BungieOAuthToken> findByUserId(Long userId);

    /** Rows due for the refresh-ahead-of-expiry job: not already flagged, and within the refresh buffer of expiry. */
    List<BungieOAuthToken> findByNeedsReauthFalseAndAccessTokenExpiresAtLessThanEqual(Instant cutoff);
}
