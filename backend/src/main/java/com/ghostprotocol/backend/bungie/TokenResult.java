package com.ghostprotocol.backend.bungie;

/** Mapped result of a token exchange — never the raw Bungie DTO. */
public record TokenResult(
        String accessToken,
        String refreshToken,
        int expiresInSeconds,
        Integer refreshExpiresInSeconds) {
}
