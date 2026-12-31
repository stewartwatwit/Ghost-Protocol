package com.ghostprotocol.backend.ingestion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/** How far one character's history sync has got, mapped onto the existing M1 table. */
@Entity
@Table(name = "sync_checkpoint")
public class SyncCheckpoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "character_id", nullable = false, unique = true)
    private Long characterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private SyncStatus status = SyncStatus.idle;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    @Column(name = "newest_period_seen")
    private Instant newestPeriodSeen;

    @Column(name = "furthest_page_scanned", nullable = false)
    private int furthestPageScanned;

    @Column(name = "backfill_complete", nullable = false)
    private boolean backfillComplete;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "consecutive_error_count", nullable = false)
    private int consecutiveErrorCount;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SyncCheckpoint() {
    }

    SyncCheckpoint(Long characterId) {
        this.characterId = characterId;
    }

    public Long getCharacterId() {
        return characterId;
    }

    public SyncStatus getStatus() {
        return status;
    }

    void setStatus(SyncStatus status) {
        this.status = status;
    }

    public Instant getLastSyncedAt() {
        return lastSyncedAt;
    }

    void setLastSyncedAt(Instant lastSyncedAt) {
        this.lastSyncedAt = lastSyncedAt;
    }

    public Instant getNewestPeriodSeen() {
        return newestPeriodSeen;
    }

    void setNewestPeriodSeen(Instant newestPeriodSeen) {
        this.newestPeriodSeen = newestPeriodSeen;
    }

    public int getFurthestPageScanned() {
        return furthestPageScanned;
    }

    void setFurthestPageScanned(int furthestPageScanned) {
        this.furthestPageScanned = furthestPageScanned;
    }

    public boolean isBackfillComplete() {
        return backfillComplete;
    }

    void setBackfillComplete(boolean backfillComplete) {
        this.backfillComplete = backfillComplete;
    }

    public String getLastError() {
        return lastError;
    }

    void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public int getConsecutiveErrorCount() {
        return consecutiveErrorCount;
    }

    void setConsecutiveErrorCount(int consecutiveErrorCount) {
        this.consecutiveErrorCount = consecutiveErrorCount;
    }
}
