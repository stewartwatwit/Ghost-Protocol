package com.ghostprotocol.backend.guardian;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CharacterRepository extends JpaRepository<Character, Long> {

    Optional<Character> findByLinkedDestinyAccountIdAndDestinyCharacterId(
            Long linkedDestinyAccountId, String destinyCharacterId);

    List<Character> findByLinkedDestinyAccountIdIn(Collection<Long> linkedDestinyAccountIds);

    List<Character> findByDestinyCharacterIdIn(Collection<String> destinyCharacterIds);

    void deleteAllByLinkedDestinyAccountId(Long linkedDestinyAccountId);
}
