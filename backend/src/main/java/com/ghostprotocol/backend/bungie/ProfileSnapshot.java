package com.ghostprotocol.backend.bungie;

import java.time.Instant;
import java.util.List;

/** Mapped GetProfile (components=200) result — never the raw Bungie DTO. */
public record ProfileSnapshot(
        List<CharacterSnapshot> characters,
        Instant responseMintedTimestamp) {
}
