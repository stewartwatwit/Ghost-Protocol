package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.bungie.CharacterSnapshot;
import com.ghostprotocol.backend.bungie.LinkedProfileCard;
import com.ghostprotocol.backend.bungie.ProfileSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The single transactional write step of a guardian sync, kept as its own
 * bean (rather than a method on GuardianSyncService) so @Transactional goes
 * through the Spring proxy rather than a same-class self-invocation that
 * would silently skip it — GuardianSyncService must finish both Bungie
 * calls before this opens.
 */
@Service
class GuardianSyncWriter {

    private final LinkedDestinyAccountRepository accountRepository;
    private final CharacterRepository characterRepository;

    GuardianSyncWriter(LinkedDestinyAccountRepository accountRepository, CharacterRepository characterRepository) {
        this.accountRepository = accountRepository;
        this.characterRepository = characterRepository;
    }

    @Transactional
    void applySync(Long userId, List<LinkedProfileCard> cards, LinkedProfileCard primary, ProfileSnapshot profile) {
        // Validate every card before writing any of them, so a conflict on
        // card N never leaves cards 1..N-1 written (belt-and-suspenders with
        // the transaction rollback the thrown exception also triggers).
        Map<LinkedProfileCard, LinkedDestinyAccount> existingByCard = new LinkedHashMap<>();
        for (LinkedProfileCard card : cards) {
            LinkedDestinyAccount existing = accountRepository
                    .findByDestinyMembershipIdAndMembershipType(card.destinyMembershipId(), card.membershipType())
                    .orElse(null);
            if (existing != null && !existing.getUserId().equals(userId)) {
                throw new GuardianAccountConflictException(card.destinyMembershipId(), card.membershipType());
            }
            existingByCard.put(card, existing);
        }

        Long primaryAccountId = null;
        for (LinkedProfileCard card : cards) {
            LinkedDestinyAccount account = upsertAccount(userId, card, existingByCard.get(card));
            if (card == primary) {
                primaryAccountId = account.getId();
            }
        }

        if (primaryAccountId != null && profile != null) {
            for (CharacterSnapshot snapshot : profile.characters()) {
                upsertCharacter(primaryAccountId, snapshot, profile.responseMintedTimestamp());
            }
            deleteStaleCharacters(userId, primaryAccountId);
        }
    }

    private LinkedDestinyAccount upsertAccount(Long userId, LinkedProfileCard card, LinkedDestinyAccount existing) {
        LinkedDestinyAccount account = existing != null ? existing : new LinkedDestinyAccount();
        account.setUserId(userId);
        account.setDestinyMembershipId(card.destinyMembershipId());
        account.setMembershipType(card.membershipType());
        account.setCrossSavePrimary(card.isCrossSavePrimary());
        account.setOverridden(card.isOverridden());
        account.setCrossSaveOverrideType(card.crossSaveOverride());
        account.setApplicableMembershipTypes(card.applicableMembershipTypes().toArray(new Integer[0]));
        account.setLastProfileSyncAt(Instant.now());
        return accountRepository.save(account);
    }

    private void upsertCharacter(Long linkedDestinyAccountId, CharacterSnapshot snapshot, Instant mintedAt) {
        Character character = characterRepository
                .findByLinkedDestinyAccountIdAndDestinyCharacterId(linkedDestinyAccountId, snapshot.destinyCharacterId())
                .orElseGet(Character::new);
        character.setLinkedDestinyAccountId(linkedDestinyAccountId);
        character.setDestinyCharacterId(snapshot.destinyCharacterId());
        character.setClassType(snapshot.classType());
        character.setRaceType(snapshot.raceType());
        character.setGenderType(snapshot.genderType());
        character.setLightLevel(snapshot.lightLevel());
        character.setLastPlayedAt(snapshot.lastPlayedAt());
        character.setMinutesPlayedTotal(snapshot.minutesPlayedTotal());
        character.setEmblemPath(snapshot.emblemPath());
        character.setProfileMintedAt(mintedAt);
        characterRepository.save(character);
    }

    /** An account that held characters from a prior sync but lost primary status this run gets cleaned up. */
    private void deleteStaleCharacters(Long userId, Long primaryAccountId) {
        for (LinkedDestinyAccount account : accountRepository.findByUserId(userId)) {
            if (!account.getId().equals(primaryAccountId)) {
                characterRepository.deleteAllByLinkedDestinyAccountId(account.getId());
            }
        }
    }
}
