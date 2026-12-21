package com.ghostprotocol.backend.bungie;

import java.util.List;

/**
 * Mapped GetLinkedProfiles result — never the raw Bungie DTO. cards is
 * empty when Bungie returned no cards or no Response at all.
 * erroredAccounts are the profilesWithErrors entries Bungie believes are
 * valid but couldn't load; anyErroredAccountUnidentified is true when at
 * least one such entry had no usable membership ID or type, so it can't
 * be matched to a saved account.
 */
public record LinkedProfiles(
        List<LinkedProfileCard> cards,
        List<ErroredAccount> erroredAccounts,
        boolean anyErroredAccountUnidentified) {

    public record ErroredAccount(String destinyMembershipId, int membershipType) {
    }
}
