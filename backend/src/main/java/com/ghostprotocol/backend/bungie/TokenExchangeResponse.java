package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Raw shape of Bungie's token-exchange response. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record TokenExchangeResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("expires_in") int expiresIn,
        @JsonProperty("refresh_expires_in") Integer refreshExpiresIn) {
}
