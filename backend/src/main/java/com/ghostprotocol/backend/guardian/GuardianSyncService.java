package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.bungie.BungieProfileClient;
import com.ghostprotocol.backend.bungie.LinkedProfileCard;
import com.ghostprotocol.backend.bungie.LinkedProfiles;
import com.ghostprotocol.backend.bungie.ProfileSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Discovers a user's linked Destiny accounts, resolves cross-save primary,
 * fetches that account's characters, and persists all of it. Both Bungie
 * calls finish before GuardianSyncWriter's single @Transactional write step
 * opens — no caller is wired up yet (M3 step 1, ticket 03/04).
 *
 * A saved account Bungie no longer returns is deleted, unless Bungie listed
 * it as failed to load (or listed a failure it couldn't identify), in which
 * case it's kept (issue #27).
 */
@Service
public class GuardianSyncService {

    private static final Logger log = LoggerFactory.getLogger(GuardianSyncService.class);

    private final BungieProfileClient bungieProfileClient;
    private final GuardianSyncWriter guardianSyncWriter;
    private final LinkedDestinyAccountRepository accountRepository;

    public GuardianSyncService(BungieProfileClient bungieProfileClient, GuardianSyncWriter guardianSyncWriter,
            LinkedDestinyAccountRepository accountRepository) {
        this.bungieProfileClient = bungieProfileClient;
        this.guardianSyncWriter = guardianSyncWriter;
        this.accountRepository = accountRepository;
    }

    public void sync(User user, String accessToken) {
        LinkedProfiles linkedProfiles = bungieProfileClient.getLinkedProfiles(user.getBungieMembershipId(), accessToken);
        List<LinkedProfileCard> cards = linkedProfiles.cards();
        if (cards.isEmpty()) {
            log.info("Bungie returned no linked profiles for userId={}, leaving saved accounts untouched", user.getId());
            return;
        }
        if (linkedProfiles.anyErroredAccountUnidentified()) {
            log.info("Bungie listed a failed profile without a usable membership ID or type for userId={}, "
                    + "deleting no accounts", user.getId());
        }

        List<LinkedDestinyAccount> keptAccounts = new ArrayList<>();
        Set<Long> deletedAccountIds = new HashSet<>();
        for (LinkedDestinyAccount account : accountRepository.findByUserId(user.getId())) {
            if (isReturned(account, cards)) {
                continue;
            }
            if (linkedProfiles.anyErroredAccountUnidentified() || linkedProfiles.erroredAccounts().contains(
                    new LinkedProfiles.ErroredAccount(account.getDestinyMembershipId(), account.getMembershipType()))) {
                log.info("Keeping linkedDestinyAccountId={}, which Bungie didn't return", account.getId());
                keptAccounts.add(account);
            } else {
                deletedAccountIds.add(account.getId());
            }
        }

        // The main account is chosen from what will be saved afterwards,
        // the same set GuardianProfileService reads, so the two agree. A
        // flagged returned card overrides a kept row's stale flag, which
        // GuardianSyncWriter clears.
        boolean anyCardFlagged = cards.stream().anyMatch(LinkedProfileCard::isCrossSavePrimary);
        List<MainCandidate> savedAfterSync = new ArrayList<>();
        cards.forEach(card -> savedAfterSync.add(new MainCandidate(card, card.isCrossSavePrimary())));
        keptAccounts.forEach(account ->
                savedAfterSync.add(new MainCandidate(null, !anyCardFlagged && account.isCrossSavePrimary())));
        MainCandidate main = MainAccountRule.resolve(savedAfterSync, MainCandidate::flagged);

        // A kept row as main means its characters stay as saved: nothing to fetch.
        LinkedProfileCard primary = main == null ? null : main.card();
        ProfileSnapshot profile = primary == null
                ? null
                : bungieProfileClient.fetchProfile(primary.destinyMembershipId(), primary.membershipType(), accessToken);

        guardianSyncWriter.applySync(user.getId(), cards, deletedAccountIds, primary, profile);
    }

    /** A saved-after-sync account as the main-account rule sees it; card is null for a kept row. */
    private record MainCandidate(LinkedProfileCard card, boolean flagged) {
    }

    private static boolean isReturned(LinkedDestinyAccount account, List<LinkedProfileCard> cards) {
        return cards.stream().anyMatch(card -> card.destinyMembershipId().equals(account.getDestinyMembershipId())
                && card.membershipType() == account.getMembershipType());
    }
}
