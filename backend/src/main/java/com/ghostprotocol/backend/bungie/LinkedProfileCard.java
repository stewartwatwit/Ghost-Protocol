package com.ghostprotocol.backend.bungie;

import java.util.List;

/** Mapped GetLinkedProfiles card — never the raw Bungie DTO. */
public record LinkedProfileCard(
        String destinyMembershipId,
        int membershipType,
        boolean isCrossSavePrimary,
        boolean isOverridden,
        Integer crossSaveOverride,
        List<Integer> applicableMembershipTypes) {
}
