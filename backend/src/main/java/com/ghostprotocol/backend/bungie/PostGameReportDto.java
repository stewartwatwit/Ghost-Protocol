package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Raw shape of GetPostGameCarnageReport's Response. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record PostGameReportDto(
        Instant period,
        Boolean activityWasStartedFromBeginning,
        ActivityHistoryDto.DetailsDto activityDetails,
        List<EntryDto> entries) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EntryDto(
            String characterId,
            Integer standing,
            PlayerDto player,
            Map<String, ActivityHistoryDto.StatDto> values,
            ExtendedDto extended) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PlayerDto(UserInfoDto destinyUserInfo) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserInfoDto(
            String membershipId,
            Integer membershipType,
            String displayName,
            String bungieGlobalDisplayName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExtendedDto(Map<String, ActivityHistoryDto.StatDto> values, List<WeaponDto> weapons) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record WeaponDto(Long referenceId, Map<String, ActivityHistoryDto.StatDto> values) {
    }
}
