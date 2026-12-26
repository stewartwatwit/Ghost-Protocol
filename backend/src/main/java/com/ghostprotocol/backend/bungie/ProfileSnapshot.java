package com.ghostprotocol.backend.bungie;

import java.time.Instant;
import java.util.List;

/**
 * Mapped GetProfile (components=200) result — never the raw Bungie DTO.
 * characters is null when the Characters component is unavailable in a
 * successful reply (missing component, Bungie-privacy-disabled, or a component
 * without data) — never confused with a confirmed-empty list.
 */
public record ProfileSnapshot(
        List<CharacterSnapshot> characters,
        Instant responseMintedTimestamp) {
}
