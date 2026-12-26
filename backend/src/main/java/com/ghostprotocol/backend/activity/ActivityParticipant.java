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
import java.util.HashMap;
import java.util.Map;

/**
 * One character's part in an activity. characterId is set only for a Ghost
 * Protocol user's saved character; everyone else has a slim row.
 */
@Entity
@Table(name = "activity_participant",
        uniqueConstraints = @UniqueConstraint(columnNames = {"activity_id", "bungie_character_id"}))
public class ActivityParticipant {

    static final String PRESENT = "present";
    static final String ABSENT = "absent";
    static final String UNKNOWN = "unknown";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "activity_id", nullable = false)
    private Long activityId;

    @Column(name = "bungie_character_id", nullable = false)
    private String bungieCharacterId;

    @Column(name = "character_id")
    private Long characterId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "bungie_destiny_user_info")
    private DestinyUserInfo bungieDestinyUserInfo;

    @Column(name = "standing")
    private Integer standing;

    @Column(name = "completed")
    private Boolean completed;

    @Column(name = "kills")
    private Integer kills;

    @Column(name = "deaths")
    private Integer deaths;

    @Column(name = "assists")
    private Integer assists;

    @Column(name = "score")
    private Integer score;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "`values`", nullable = false)
    private Map<String, BigDecimal> values = new HashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extended_values")
    private Map<String, BigDecimal> extendedValues;

    @Column(name = "weapon_data_status", nullable = false)
    private String weaponDataStatus = UNKNOWN;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ActivityParticipant() {
    }

    ActivityParticipant(Long activityId, String bungieCharacterId) {
        this.activityId = activityId;
        this.bungieCharacterId = bungieCharacterId;
    }

    public Long getId() {
        return id;
    }

    public Long getActivityId() {
        return activityId;
    }

    public String getBungieCharacterId() {
        return bungieCharacterId;
    }

    public Long getCharacterId() {
        return characterId;
    }

    void setCharacterId(Long characterId) {
        this.characterId = characterId;
    }

    public DestinyUserInfo getBungieDestinyUserInfo() {
        return bungieDestinyUserInfo;
    }

    void setBungieDestinyUserInfo(DestinyUserInfo bungieDestinyUserInfo) {
        this.bungieDestinyUserInfo = bungieDestinyUserInfo;
    }

    public Integer getStanding() {
        return standing;
    }

    void setStanding(Integer standing) {
        this.standing = standing;
    }

    public Boolean getCompleted() {
        return completed;
    }

    void setCompleted(Boolean completed) {
        this.completed = completed;
    }

    public Integer getKills() {
        return kills;
    }

    void setKills(Integer kills) {
        this.kills = kills;
    }

    public Integer getDeaths() {
        return deaths;
    }

    void setDeaths(Integer deaths) {
        this.deaths = deaths;
    }

    public Integer getAssists() {
        return assists;
    }

    void setAssists(Integer assists) {
        this.assists = assists;
    }

    public Integer getScore() {
        return score;
    }

    void setScore(Integer score) {
        this.score = score;
    }

    public Map<String, BigDecimal> getValues() {
        return values;
    }

    void setValues(Map<String, BigDecimal> values) {
        this.values = values;
    }

    public Map<String, BigDecimal> getExtendedValues() {
        return extendedValues;
    }

    void setExtendedValues(Map<String, BigDecimal> extendedValues) {
        this.extendedValues = extendedValues;
    }

    public String getWeaponDataStatus() {
        return weaponDataStatus;
    }

    void setWeaponDataStatus(String weaponDataStatus) {
        this.weaponDataStatus = weaponDataStatus;
    }
}
