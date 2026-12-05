package com.ghostprotocol.backend.guardian;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CharacterRepository extends JpaRepository<Character, Long> {

    Optional<Character> findByLinkedDestinyAccountIdAndDestinyCharacterId(
            Long linkedDestinyAccountId, String destinyCharacterId);

    void deleteAllByLinkedDestinyAccountId(Long linkedDestinyAccountId);
}
