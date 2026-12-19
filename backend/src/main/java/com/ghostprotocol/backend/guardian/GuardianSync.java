package com.ghostprotocol.backend.guardian;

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

import java.time.Duration;
import java.time.Instant;

/**
 * The state of one user's latest Guardian sync. Its own table, keyed by userId
 * like BungieOAuthToken, so Guardian data stays out of the auth module's User
 * entity (whose saves write every column).
 */
@Entity
@Table(name = "guardian_sync")
public class GuardianSync {

    /**
     * A pending sync this old is treated as lost (e.g. cut off by a server
     * restart). The single definition of that rule, used both to report such a
     * row as failed and to let a new login start a fresh sync over it.
     */
    private static final Duration STUCK_AFTER = Duration.ofMinutes(5);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private GuardianSyncStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    /** True while a sync is pending and not yet old enough to be considered lost. */
    public boolean isRunningAt(Instant now) {
        return status == GuardianSyncStatus.pending && startedAt.plus(STUCK_AFTER).isAfter(now);
    }

    /** The status to report: a pending sync that is no longer running reads as failed. */
    public GuardianSyncStatus statusAt(Instant now) {
        return status == GuardianSyncStatus.pending && !isRunningAt(now) ? GuardianSyncStatus.failed : status;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public GuardianSyncStatus getStatus() {
        return status;
    }

    public void setStatus(GuardianSyncStatus status) {
        this.status = status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
