package com.ghostprotocol.backend.guardian;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One per-platform Destiny card from GetLinkedProfiles, mapped onto the existing M1 table. */
@Entity
@Table(name = "linked_destiny_account",
        uniqueConstraints = @UniqueConstraint(columnNames = {"destiny_membership_id", "membership_type"}))
public class LinkedDestinyAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "destiny_membership_id", nullable = false)
    private String destinyMembershipId;

    @Column(name = "membership_type", nullable = false)
    private Integer membershipType;

    @Column(name = "is_cross_save_primary", nullable = false)
    private boolean crossSavePrimary;

    @Column(name = "is_overridden", nullable = false)
    private boolean overridden;

    @Column(name = "cross_save_override_type")
    private Integer crossSaveOverrideType;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "applicable_membership_types")
    private Integer[] applicableMembershipTypes;

    @Column(name = "last_profile_sync_at")
    private Instant lastProfileSyncAt;

    /** `present`/`absent`/`unknown`, same vocabulary as `activity_participant.weapon_data_status`. */
    @Column(name = "characters_component_status", nullable = false)
    private String charactersComponentStatus = "unknown";

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getDestinyMembershipId() {
        return destinyMembershipId;
    }

    public void setDestinyMembershipId(String destinyMembershipId) {
        this.destinyMembershipId = destinyMembershipId;
    }

    public Integer getMembershipType() {
        return membershipType;
    }

    public void setMembershipType(Integer membershipType) {
        this.membershipType = membershipType;
    }

    public boolean isCrossSavePrimary() {
        return crossSavePrimary;
    }

    public void setCrossSavePrimary(boolean crossSavePrimary) {
        this.crossSavePrimary = crossSavePrimary;
    }

    public boolean isOverridden() {
        return overridden;
    }

    public void setOverridden(boolean overridden) {
        this.overridden = overridden;
    }

    public Integer getCrossSaveOverrideType() {
        return crossSaveOverrideType;
    }

    public void setCrossSaveOverrideType(Integer crossSaveOverrideType) {
        this.crossSaveOverrideType = crossSaveOverrideType;
    }

    public Integer[] getApplicableMembershipTypes() {
        return applicableMembershipTypes;
    }

    public void setApplicableMembershipTypes(Integer[] applicableMembershipTypes) {
        this.applicableMembershipTypes = applicableMembershipTypes;
    }

    public Instant getLastProfileSyncAt() {
        return lastProfileSyncAt;
    }

    public void setLastProfileSyncAt(Instant lastProfileSyncAt) {
        this.lastProfileSyncAt = lastProfileSyncAt;
    }

    public String getCharactersComponentStatus() {
        return charactersComponentStatus;
    }

    public void setCharactersComponentStatus(String charactersComponentStatus) {
        this.charactersComponentStatus = charactersComponentStatus;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
