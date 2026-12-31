package com.ghostprotocol.backend.guardian;

/** A character on a user's main account, with the account details a Bungie request for it needs. */
public record MainAccountCharacter(Character character, int membershipType, String destinyMembershipId) {
}
