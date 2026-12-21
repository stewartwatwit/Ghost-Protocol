package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.guardian.GuardianProfileResponse.GuardianCharacter;
import com.ghostprotocol.backend.guardian.GuardianProfileResponse.LinkedAccount;
import com.ghostprotocol.backend.guardian.GuardianProfileResponse.SyncState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Read side of the guardian module: the user's saved linked accounts and
 * characters, never a Bungie call. Everything is queried by user ID only.
 */
@Service
public class GuardianProfileService {

    private final LinkedDestinyAccountRepository accountRepository;
    private final CharacterRepository characterRepository;
    private final GuardianSyncRepository syncRepository;

    public GuardianProfileService(
            LinkedDestinyAccountRepository accountRepository,
            CharacterRepository characterRepository,
            GuardianSyncRepository syncRepository) {
        this.accountRepository = accountRepository;
        this.characterRepository = characterRepository;
        this.syncRepository = syncRepository;
    }

    @Transactional(readOnly = true)
    public GuardianProfileResponse getProfile(Long userId) {
        List<LinkedDestinyAccount> accounts = accountRepository.findByUserId(userId);
        LinkedDestinyAccount main = MainAccountRule.resolve(accounts, LinkedDestinyAccount::isCrossSavePrimary);

        Map<Long, List<GuardianCharacter>> charactersByAccountId = characterRepository
                .findByLinkedDestinyAccountIdIn(accounts.stream().map(LinkedDestinyAccount::getId).toList())
                .stream()
                // Sorted in Java: H2 and Postgres place nulls differently.
                .sorted(Comparator.comparing(Character::getLastPlayedAt,
                        Comparator.nullsLast(Comparator.<Instant>reverseOrder())))
                .collect(Collectors.groupingBy(Character::getLinkedDestinyAccountId,
                        Collectors.mapping(GuardianProfileService::toCharacter, Collectors.toList())));

        List<LinkedAccount> linkedAccounts = accounts.stream()
                .sorted(Comparator.comparing((LinkedDestinyAccount account) -> account != main)
                        .thenComparing(LinkedDestinyAccount::getId))
                .map(account -> new LinkedAccount(
                        account.getId(),
                        account.getDestinyMembershipId(),
                        account.getMembershipType(),
                        account == main,
                        account.getLastProfileSyncAt(),
                        account.getCharactersComponentStatus(),
                        charactersByAccountId.getOrDefault(account.getId(), List.of())))
                .toList();
        SyncState sync = syncRepository.findByUserId(userId)
                .map(row -> new SyncState(
                        row.statusAt(Instant.now()).name(), row.getStartedAt(), row.getFinishedAt()))
                .orElse(null);
        return new GuardianProfileResponse(linkedAccounts, sync);
    }

    private static GuardianCharacter toCharacter(Character character) {
        return new GuardianCharacter(
                character.getId(),
                character.getDestinyCharacterId(),
                character.getClassType(),
                character.getRaceType(),
                character.getGenderType(),
                character.getLightLevel(),
                character.getMinutesPlayedTotal(),
                character.getLastPlayedAt(),
                character.getEmblemPath(),
                character.getProfileMintedAt());
    }
}
