package com.ghostprotocol.backend.weapon;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ManifestVersionRepository extends JpaRepository<ManifestVersion, Long> {

    Optional<ManifestVersion> findByVersion(String version);

    Optional<ManifestVersion> findFirstByLocaleOrderBySyncedAtDesc(String locale);
}
