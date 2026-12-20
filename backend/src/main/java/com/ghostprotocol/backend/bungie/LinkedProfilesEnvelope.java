package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Raw shape of GetLinkedProfiles' response envelope. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record LinkedProfilesEnvelope(@JsonProperty("Response") LinkedProfilesResponseDto response) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record LinkedProfilesResponseDto(List<ProfileDto> profiles, List<ErrorProfileDto> profilesWithErrors) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProfileDto(
            String membershipId,
            int membershipType,
            boolean isCrossSavePrimary,
            boolean isOverridden,
            Integer crossSaveOverride,
            List<Integer> applicableMembershipTypes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorProfileDto(InfoCardDto infoCard) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record InfoCardDto(String membershipId, Integer membershipType) {
    }
}
