package com.ghostprotocol.backend.ingestion;

/** Lowercase constant names so @Enumerated(EnumType.STRING) matches sync_checkpoint.status's CHECK constraint. */
public enum SyncStatus {
    idle,
    in_progress,
    error
}
