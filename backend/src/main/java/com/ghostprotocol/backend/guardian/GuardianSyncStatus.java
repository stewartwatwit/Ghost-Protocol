package com.ghostprotocol.backend.guardian;

/** Lowercase constant names so @Enumerated(EnumType.STRING) matches guardian_sync.status's CHECK constraint. */
public enum GuardianSyncStatus {
    pending,
    succeeded,
    failed
}
