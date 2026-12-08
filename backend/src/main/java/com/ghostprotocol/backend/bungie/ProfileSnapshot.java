package com.ghostprotocol.backend.bungie;

import java.time.Instant;
import java.util.List;

/**
 * Mapped GetProfile (components=200) result — never the raw Bungie DTO.
 * characters is null when the Characters component is unavailable (missing
 * Response, missing component, or Bungie-privacy-disabled) — never confused
 * with a confirmed-empty list.
 */
public record ProfileSnapshot(
        List<CharacterSnapshot> characters,
        Instant responseMintedTimestamp) {
}
