package com.ghostprotocol.backend.auth;

/** Published inside the login transaction. Carries only the user ID, never a token. */
public record UserLoggedInEvent(Long userId) {
}
