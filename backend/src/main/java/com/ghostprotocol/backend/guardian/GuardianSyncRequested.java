package com.ghostprotocol.backend.guardian;

/** Published inside the login transaction once the sync row is pending; the sync itself starts after commit. */
record GuardianSyncRequested(Long userId) {
}
