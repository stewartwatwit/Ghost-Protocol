package com.ghostprotocol.backend.bungie;

/** Mapped result of a membership lookup — never the raw Bungie DTO. */
public record MembershipResult(
        String bungieMembershipId,
        String displayName) {
}
