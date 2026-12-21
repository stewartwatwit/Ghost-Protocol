package com.ghostprotocol.backend.bungie;

import java.math.BigDecimal;
import java.util.Map;

/** One activity in a character's history, with that character's stats. A missing stat has no entry. */
public record HistoryActivity(ActivityDetails activity, Map<String, BigDecimal> values) {
}
