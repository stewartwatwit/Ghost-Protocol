package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.bungie.BungieProfileClient;
import com.ghostprotocol.backend.bungie.LinkedProfileCard;
import com.ghostprotocol.backend.bungie.ProfileSnapshot;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Discovers a user's linked Destiny accounts, resolves cross-save primary,
 * fetches that account's characters, and persists all of it. Both Bungie
 * calls finish before GuardianSyncWriter's single @Transactional write step
 * opens — no caller is wired up yet (M3 step 1, ticket 03/04).
 */
@Service
public class GuardianSyncService {

    private final BungieProfileClient bungieProfileClient;
    private final GuardianSyncWriter guardianSyncWriter;

    public GuardianSyncService(BungieProfileClient bungieProfileClient, GuardianSyncWriter guardianSyncWriter) {
        this.bungieProfileClient = bungieProfileClient;
        this.guardianSyncWriter = guardianSyncWriter;
    }

    public void sync(User user, String accessToken) {
        List<LinkedProfileCard> cards = bungieProfileClient.getLinkedProfiles(user.getBungieMembershipId(), accessToken);
        if (cards.isEmpty()) {
            return;
        }

        LinkedProfileCard primary = resolvePrimary(cards);
        ProfileSnapshot profile = primary == null
                ? null
                : bungieProfileClient.fetchProfile(primary.destinyMembershipId(), primary.membershipType(), accessToken);

        guardianSyncWriter.applySync(user.getId(), cards, primary, profile);
    }

    /**
     * The isCrossSavePrimary-flagged card wins; with none flagged, a lone
     * card is treated as primary by default; otherwise no primary is
     * resolved, per API_FEASIBILITY.md section 2's design decision.
     */
    private static LinkedProfileCard resolvePrimary(List<LinkedProfileCard> cards) {
        List<LinkedProfileCard> flaggedPrimary = cards.stream().filter(LinkedProfileCard::isCrossSavePrimary).toList();
        if (flaggedPrimary.size() == 1) {
            return flaggedPrimary.get(0);
        }
        if (flaggedPrimary.isEmpty() && cards.size() == 1) {
            return cards.get(0);
        }
        return null;
    }
}
