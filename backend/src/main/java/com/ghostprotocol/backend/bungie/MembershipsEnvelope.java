package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Raw shape of GetMembershipsForCurrentUser's response envelope. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record MembershipsEnvelope(@JsonProperty("Response") MembershipsResponseDto response) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MembershipsResponseDto(BungieNetUserDto bungieNetUser) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BungieNetUserDto(String membershipId, String displayName) {
    }
}
