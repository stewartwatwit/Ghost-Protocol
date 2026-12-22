package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Raw shape of GetActivityHistory's Response, plus the parts a PGCR shares. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ActivityHistoryDto(List<ItemDto> activities) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemDto(Instant period, DetailsDto activityDetails, Map<String, StatDto> values) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DetailsDto(
            String instanceId,
            Long directorActivityHash,
            Long referenceId,
            Integer mode,
            List<Integer> modes,
            Boolean isPrivate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StatDto(BasicDto basic) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BasicDto(BigDecimal value) {
    }
}
