package com.ghostprotocol.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface BungieOAuthTokenRepository extends JpaRepository<BungieOAuthToken, Long> {

    Optional<BungieOAuthToken> findByUserId(Long userId);
}
