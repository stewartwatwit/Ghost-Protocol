package com.ghostprotocol.backend.guardian;

/** Published after a login's Guardian sync has succeeded and been saved. Carries only the user ID, never a token. */
public record GuardianSyncSucceeded(Long userId) {
}
