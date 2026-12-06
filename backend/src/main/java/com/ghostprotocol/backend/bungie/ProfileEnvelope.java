package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;

/** Raw shape of GetProfile's response envelope, Characters (200) component only. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ProfileEnvelope(@JsonProperty("Response") ProfileResponseDto response) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProfileResponseDto(CharactersComponentDto characters, Instant responseMintedTimestamp) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CharactersComponentDto(Map<String, CharacterDto> data, Boolean disabled) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CharacterDto(
            String characterId,
            Integer classType,
            Integer raceType,
            Integer genderType,
            Integer light,
            Instant dateLastPlayed,
            // Bungie's schema types this as a string, not a number.
            String minutesPlayedTotal,
            String emblemPath) {
    }
}
