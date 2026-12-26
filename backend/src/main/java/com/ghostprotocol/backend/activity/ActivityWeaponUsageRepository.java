package com.ghostprotocol.backend.activity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ActivityWeaponUsageRepository extends JpaRepository<ActivityWeaponUsage, Long> {

    List<ActivityWeaponUsage> findByActivityParticipantId(Long activityParticipantId);
}
