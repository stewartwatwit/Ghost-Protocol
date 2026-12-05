package com.ghostprotocol.backend.bungie;

import java.time.Instant;

/**
 * Mapped per-character data from GetProfile's Characters (200) component.
 * Every field is nullable per API_FEASIBILITY.md section 2 — an optional
 * component must never be assumed present.
 */
public record CharacterSnapshot(
        String destinyCharacterId,
        Integer classType,
        Integer raceType,
        Integer genderType,
        Integer lightLevel,
        Instant lastPlayedAt,
        Integer minutesPlayedTotal,
        String emblemPath) {
}
