package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** The wrapper around every Bungie Platform reply. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record BungieEnvelope<T>(
        @JsonProperty("Response") T response,
        @JsonProperty("ErrorCode") Integer errorCode,
        @JsonProperty("ThrottleSeconds") Integer throttleSeconds) {
}
