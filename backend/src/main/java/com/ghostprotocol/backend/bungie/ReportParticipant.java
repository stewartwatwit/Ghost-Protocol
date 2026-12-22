package com.ghostprotocol.backend.bungie;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * One player's part in a report. The stat maps stay apart so names can't
 * clash, and a missing stat has no entry. weapons is null when Bungie sent no
 * weapon data, which is not the same as a confirmed-empty list.
 */
public record ReportParticipant(
        String characterId,
        String membershipId,
        Integer membershipType,
        String displayName,
        Integer standing,
        Map<String, BigDecimal> values,
        Map<String, BigDecimal> extendedValues,
        List<ReportWeapon> weapons) {
}
