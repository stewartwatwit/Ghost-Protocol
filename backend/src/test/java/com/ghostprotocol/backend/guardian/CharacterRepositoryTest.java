package com.ghostprotocol.backend.guardian;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the repository against a real database technology boundary (H2
 * in Postgres-compatible mode), per the same precedent as
 * BungieOAuthTokenRepositoryTest (M3 step 1, ticket 02).
 */
@DataJpaTest
class CharacterRepositoryTest {

    @Autowired
    private CharacterRepository characterRepository;

    @Test
    void savesAndFindsByLinkedDestinyAccountIdAndDestinyCharacterId() {
        Character character = newCharacter(1L, "999888");
        characterRepository.save(character);

        Optional<Character> found =
                characterRepository.findByLinkedDestinyAccountIdAndDestinyCharacterId(1L, "999888");

        assertThat(found).isPresent();
        assertThat(found.get().getLightLevel()).isEqualTo(1810);
        assertThat(found.get().getEmblemPath()).isEqualTo("/common/destiny2_content/icons/abc123.jpg");
    }

    @Test
    void deleteAllByLinkedDestinyAccountIdRemovesOnlyThatAccountsCharacters() {
        characterRepository.save(newCharacter(1L, "999888"));
        characterRepository.save(newCharacter(2L, "111222"));

        characterRepository.deleteAllByLinkedDestinyAccountId(1L);

        assertThat(characterRepository.findByLinkedDestinyAccountIdAndDestinyCharacterId(1L, "999888")).isEmpty();
        assertThat(characterRepository.findByLinkedDestinyAccountIdAndDestinyCharacterId(2L, "111222")).isPresent();
    }

    @Test
    void enforcesUniqueLinkedDestinyAccountIdAndDestinyCharacterId() {
        characterRepository.save(newCharacter(1L, "999888"));
        characterRepository.flush();

        assertThatThrownBy(() -> {
            characterRepository.save(newCharacter(1L, "999888"));
            characterRepository.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static Character newCharacter(Long linkedDestinyAccountId, String destinyCharacterId) {
        Character character = new Character();
        character.setLinkedDestinyAccountId(linkedDestinyAccountId);
        character.setDestinyCharacterId(destinyCharacterId);
        character.setClassType(1);
        character.setRaceType(0);
        character.setGenderType(1);
        character.setLightLevel(1810);
        character.setLastPlayedAt(Instant.parse("2026-11-20T12:34:56Z"));
        character.setMinutesPlayedTotal(92676);
        character.setEmblemPath("/common/destiny2_content/icons/abc123.jpg");
        character.setProfileMintedAt(Instant.parse("2026-12-01T00:00:00Z"));
        return character;
    }
}
