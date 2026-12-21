package com.ghostprotocol.backend.bungie;

import java.math.BigDecimal;
import java.util.Map;

/** One weapon a player used; referenceId is its item hash. */
public record ReportWeapon(Long referenceId, Map<String, BigDecimal> values) {
}
