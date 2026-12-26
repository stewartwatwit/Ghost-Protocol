package com.ghostprotocol.backend.activity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One Destiny activity, shared by everyone who played in it. */
@Entity
@Table(name = "activity")
public class Activity {

    static final String SUMMARY_ONLY = "summary_only";
    static final String COMPLETE = "complete";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "bungie_instance_id", nullable = false, unique = true)
    private Long bungieInstanceId;

    @Column(name = "activity_hash", nullable = false)
    private Long activityHash;

    @Column(name = "reference_id")
    private Long referenceId;

    @Column(name = "mode", nullable = false)
    private Integer mode;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "modes")
    private Integer[] modes;

    @Column(name = "period", nullable = false)
    private Instant period;

    @Column(name = "is_private", nullable = false)
    private boolean isPrivate;

    @Column(name = "was_started_from_beginning")
    private Boolean wasStartedFromBeginning;

    @Column(name = "pgcr_status", nullable = false)
    private String pgcrStatus = SUMMARY_ONLY;

    @Column(name = "pgcr_fetch_attempts", nullable = false)
    private int pgcrFetchAttempts;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public Long getBungieInstanceId() {
        return bungieInstanceId;
    }

    public Long getActivityHash() {
        return activityHash;
    }

    void setActivityHash(Long activityHash) {
        this.activityHash = activityHash;
    }

    public Long getReferenceId() {
        return referenceId;
    }

    void setReferenceId(Long referenceId) {
        this.referenceId = referenceId;
    }

    public Integer getMode() {
        return mode;
    }

    void setMode(Integer mode) {
        this.mode = mode;
    }

    public Integer[] getModes() {
        return modes;
    }

    void setModes(Integer[] modes) {
        this.modes = modes;
    }

    public Instant getPeriod() {
        return period;
    }

    void setPeriod(Instant period) {
        this.period = period;
    }

    public boolean isPrivate() {
        return isPrivate;
    }

    void setPrivate(boolean isPrivate) {
        this.isPrivate = isPrivate;
    }

    public Boolean getWasStartedFromBeginning() {
        return wasStartedFromBeginning;
    }

    void setWasStartedFromBeginning(Boolean wasStartedFromBeginning) {
        this.wasStartedFromBeginning = wasStartedFromBeginning;
    }

    public String getPgcrStatus() {
        return pgcrStatus;
    }

    void setPgcrStatus(String pgcrStatus) {
        this.pgcrStatus = pgcrStatus;
    }
}
