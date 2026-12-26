package com.ghostprotocol.backend.activity;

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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/** One participant's use of one weapon. */
@Entity
@Table(name = "activity_weapon_usage",
        uniqueConstraints = @UniqueConstraint(columnNames = {"activity_participant_id", "weapon_definition_id"}))
public class ActivityWeaponUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "activity_participant_id", nullable = false)
    private Long activityParticipantId;

    @Column(name = "weapon_definition_id", nullable = false)
    private Long weaponDefinitionId;

    @Column(name = "kills")
    private Integer kills;

    @Column(name = "precision_kills")
    private Integer precisionKills;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "`values`")
    private Map<String, BigDecimal> values;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ActivityWeaponUsage() {
    }

    ActivityWeaponUsage(Long activityParticipantId, Long weaponDefinitionId) {
        this.activityParticipantId = activityParticipantId;
        this.weaponDefinitionId = weaponDefinitionId;
    }

    public Long getActivityParticipantId() {
        return activityParticipantId;
    }

    public Long getWeaponDefinitionId() {
        return weaponDefinitionId;
    }

    public Integer getKills() {
        return kills;
    }

    void setKills(Integer kills) {
        this.kills = kills;
    }

    public Integer getPrecisionKills() {
        return precisionKills;
    }

    void setPrecisionKills(Integer precisionKills) {
        this.precisionKills = precisionKills;
    }

    public Map<String, BigDecimal> getValues() {
        return values;
    }

    void setValues(Map<String, BigDecimal> values) {
        this.values = values;
    }
}
