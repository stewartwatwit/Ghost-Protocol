package com.ghostprotocol.backend.guardian;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * A Guardian character under a LinkedDestinyAccount, mapped onto the
 * existing M1 table. Every optional-component field stays nullable per
 * API_FEASIBILITY.md section 2 — never assumed present.
 */
@Entity
@Table(name = "`character`",
        uniqueConstraints = @UniqueConstraint(columnNames = {"linked_destiny_account_id", "destiny_character_id"}))
public class Character {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "linked_destiny_account_id", nullable = false)
    private Long linkedDestinyAccountId;

    @Column(name = "destiny_character_id", nullable = false)
    private String destinyCharacterId;

    @Column(name = "class_type")
    private Integer classType;

    @Column(name = "race_type")
    private Integer raceType;

    @Column(name = "gender_type")
    private Integer genderType;

    @Column(name = "light_level")
    private Integer lightLevel;

    @Column(name = "last_played_at")
    private Instant lastPlayedAt;

    @Column(name = "minutes_played_total")
    private Integer minutesPlayedTotal;

    @Column(name = "emblem_path")
    private String emblemPath;

    @Column(name = "profile_minted_at")
    private Instant profileMintedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public Long getLinkedDestinyAccountId() {
        return linkedDestinyAccountId;
    }

    public void setLinkedDestinyAccountId(Long linkedDestinyAccountId) {
        this.linkedDestinyAccountId = linkedDestinyAccountId;
    }

    public String getDestinyCharacterId() {
        return destinyCharacterId;
    }

    public void setDestinyCharacterId(String destinyCharacterId) {
        this.destinyCharacterId = destinyCharacterId;
    }

    public Integer getClassType() {
        return classType;
    }

    public void setClassType(Integer classType) {
        this.classType = classType;
    }

    public Integer getRaceType() {
        return raceType;
    }

    public void setRaceType(Integer raceType) {
        this.raceType = raceType;
    }

    public Integer getGenderType() {
        return genderType;
    }

    public void setGenderType(Integer genderType) {
        this.genderType = genderType;
    }

    public Integer getLightLevel() {
        return lightLevel;
    }

    public void setLightLevel(Integer lightLevel) {
        this.lightLevel = lightLevel;
    }

    public Instant getLastPlayedAt() {
        return lastPlayedAt;
    }

    public void setLastPlayedAt(Instant lastPlayedAt) {
        this.lastPlayedAt = lastPlayedAt;
    }

    public Integer getMinutesPlayedTotal() {
        return minutesPlayedTotal;
    }

    public void setMinutesPlayedTotal(Integer minutesPlayedTotal) {
        this.minutesPlayedTotal = minutesPlayedTotal;
    }

    public String getEmblemPath() {
        return emblemPath;
    }

    public void setEmblemPath(String emblemPath) {
        this.emblemPath = emblemPath;
    }

    public Instant getProfileMintedAt() {
        return profileMintedAt;
    }

    public void setProfileMintedAt(Instant profileMintedAt) {
        this.profileMintedAt = profileMintedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
