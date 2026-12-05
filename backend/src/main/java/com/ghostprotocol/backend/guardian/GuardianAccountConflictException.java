package com.ghostprotocol.backend.guardian;

/** Thrown when a Bungie card from GetLinkedProfiles already belongs to a different app user. */
public class GuardianAccountConflictException extends RuntimeException {

    public GuardianAccountConflictException(String destinyMembershipId, int membershipType) {
        super("Destiny account " + destinyMembershipId + " (membershipType=" + membershipType
                + ") is already linked to a different user");
    }
}
