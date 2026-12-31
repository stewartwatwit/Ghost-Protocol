package com.ghostprotocol.backend.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SyncCheckpointRepository extends JpaRepository<SyncCheckpoint, Long> {

    Optional<SyncCheckpoint> findByCharacterId(Long characterId);
}
