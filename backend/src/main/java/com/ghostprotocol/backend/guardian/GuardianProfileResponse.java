package com.ghostprotocol.backend.guardian;

import java.time.Instant;
import java.util.List;

/** Response shape for GET /api/guardian/profile: saved data only, raw Bungie enum ints passed through. */
public record GuardianProfileResponse(List<LinkedAccount> linkedAccounts, SyncState sync) {

    /** The latest sync's state; the whole field is null for a user with no sync row. */
    public record SyncState(String status, Instant startedAt, Instant finishedAt) {
    }

    public record LinkedAccount(
            Long id,
            String destinyMembershipId,
            Integer membershipType,
            boolean primary,
            Instant lastProfileSyncAt,
            String charactersComponentStatus,
            List<GuardianCharacter> characters) {
    }

    public record GuardianCharacter(
            Long id,
            String destinyCharacterId,
            Integer classType,
            Integer raceType,
            Integer genderType,
            Integer lightLevel,
            Integer minutesPlayedTotal,
            Instant lastPlayedAt,
            String emblemPath,
            Instant profileMintedAt) {
    }
}
