package com.ghostprotocol.backend.guardian;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

/** How other modules get the characters on a user's main account. */
@Service
public class MainAccountCharacterLookup {

    private final LinkedDestinyAccountRepository accountRepository;
    private final CharacterRepository characterRepository;

    public MainAccountCharacterLookup(
            LinkedDestinyAccountRepository accountRepository, CharacterRepository characterRepository) {
        this.accountRepository = accountRepository;
        this.characterRepository = characterRepository;
    }

    /** false once the character has been deleted. */
    public boolean exists(Long characterId) {
        return characterRepository.existsById(characterId);
    }

    /** In character ID order; empty when the user has no main account. */
    @Transactional(readOnly = true)
    public List<MainAccountCharacter> charactersOf(Long userId) {
        LinkedDestinyAccount main = MainAccountRule.resolve(
                accountRepository.findByUserId(userId), LinkedDestinyAccount::isCrossSavePrimary);
        if (main == null) {
            return List.of();
        }
        return characterRepository.findByLinkedDestinyAccountIdIn(List.of(main.getId())).stream()
                .sorted(Comparator.comparing(Character::getId))
                .map(character -> new MainAccountCharacter(
                        character, main.getMembershipType(), main.getDestinyMembershipId()))
                .toList();
    }
}
