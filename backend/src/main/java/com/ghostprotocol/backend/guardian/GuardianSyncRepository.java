package com.ghostprotocol.backend.guardian;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GuardianSyncRepository extends JpaRepository<GuardianSync, Long> {

    Optional<GuardianSync> findByUserId(Long userId);
}
