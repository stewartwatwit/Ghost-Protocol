package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.bungie.CharacterSnapshot;
import com.ghostprotocol.backend.bungie.LinkedProfileCard;
import com.ghostprotocol.backend.bungie.ProfileSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The single transactional write step of a guardian sync, kept as its own
 * bean (rather than a method on GuardianSyncService) so @Transactional goes
 * through the Spring proxy rather than a same-class self-invocation that
 * would silently skip it — GuardianSyncService must finish both Bungie
 * calls before this opens.
 */
@Service
class GuardianSyncWriter {

    private static final Logger log = LoggerFactory.getLogger(GuardianSyncWriter.class);

    private final LinkedDestinyAccountRepository accountRepository;
    private final CharacterRepository characterRepository;

    GuardianSyncWriter(LinkedDestinyAccountRepository accountRepository, CharacterRepository characterRepository) {
        this.accountRepository = accountRepository;
        this.characterRepository = characterRepository;
    }

    @Transactional
    void applySync(Long userId, List<LinkedProfileCard> cards, Set<Long> deletedAccountIds,
            LinkedProfileCard primary, ProfileSnapshot profile) {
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

        // Only this user's own accounts are ever deleted or cleared. An
        // unreturned account that isn't deleted is kept, and loses a stale
        // cross-save flag once a returned card carries it instead.
        boolean anyCardFlagged = cards.stream().anyMatch(LinkedProfileCard::isCrossSavePrimary);
        for (LinkedDestinyAccount account : accountRepository.findByUserId(userId)) {
            if (deletedAccountIds.contains(account.getId())) {
                deleteAccount(account);
            } else if (anyCardFlagged && account.isCrossSavePrimary() && !existingByCard.containsValue(account)) {
                account.setCrossSavePrimary(false);
                accountRepository.save(account);
            }
        }

        // Honors ticket 01's null-vs-empty contract: a null characters() means
        // the component is unavailable (missing or privacy-gated), so existing
        // Character rows are left alone rather than wiped; a non-null list,
        // empty included, is a confirmed result. Computed up front so the
        // primary's status rides along with its one upsertAccount save below,
        // instead of needing a second save afterward.
        String primaryCharactersStatus = profile == null ? null : profile.characters() == null ? "absent" : "present";

        LinkedDestinyAccount primaryAccount = null;
        for (LinkedProfileCard card : cards) {
            boolean isPrimary = card == primary;
            LinkedDestinyAccount account = upsertAccount(userId, card, existingByCard.get(card),
                    isPrimary ? primaryCharactersStatus : null);
            if (isPrimary) {
                primaryAccount = account;
            }
        }

        if (primaryAccount != null && profile != null) {
            if (profile.characters() == null) {
                log.info("Characters component unavailable for linkedDestinyAccountId={}, leaving existing characters untouched",
                        primaryAccount.getId());
            } else {
                for (CharacterSnapshot snapshot : profile.characters()) {
                    upsertCharacter(primaryAccount.getId(), snapshot, profile.responseMintedTimestamp());
                }
            }
            cleanUpNonPrimaryAccounts(userId, primaryAccount.getId());
        }
    }

    /** Characters go first: the H2 test schema has no cascade from linked_destiny_account to character. */
    private void deleteAccount(LinkedDestinyAccount account) {
        log.info("Deleting linkedDestinyAccountId={}, which Bungie no longer returns", account.getId());
        characterRepository.deleteAllByLinkedDestinyAccountId(account.getId());
        accountRepository.delete(account);
    }

    /** charactersComponentStatus is left untouched when null (every non-primary card). */
    private LinkedDestinyAccount upsertAccount(
            Long userId, LinkedProfileCard card, LinkedDestinyAccount existing, String charactersComponentStatus) {
        LinkedDestinyAccount account = existing != null ? existing : new LinkedDestinyAccount();
        account.setUserId(userId);
        account.setDestinyMembershipId(card.destinyMembershipId());
        account.setMembershipType(card.membershipType());
        account.setCrossSavePrimary(card.isCrossSavePrimary());
        account.setOverridden(card.isOverridden());
        account.setCrossSaveOverrideType(card.crossSaveOverride());
        account.setApplicableMembershipTypes(card.applicableMembershipTypes().toArray(new Integer[0]));
        account.setLastProfileSyncAt(Instant.now());
        if (charactersComponentStatus != null) {
            account.setCharactersComponentStatus(charactersComponentStatus);
        }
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

    /**
     * Every non-primary account this user holds gets its stale Character
     * rows deleted (relevant the run an account loses primary status) and,
     * if not already unknown, its characters_component_status reset to
     * unknown — skipping the no-op save once it's settled there.
     */
    private void cleanUpNonPrimaryAccounts(Long userId, Long primaryAccountId) {
        for (LinkedDestinyAccount account : accountRepository.findByUserId(userId)) {
            if (!account.getId().equals(primaryAccountId)) {
                characterRepository.deleteAllByLinkedDestinyAccountId(account.getId());
                if (!"unknown".equals(account.getCharactersComponentStatus())) {
                    account.setCharactersComponentStatus("unknown");
                    accountRepository.save(account);
                }
            }
        }
    }
}
