package com.ghostprotocol.backend.bungie;

import java.time.Instant;
import java.util.List;

/**
 * What identifies and classifies one activity, as both the history and the
 * post-game report carry it. instanceId, period, directorActivityHash and
 * mode are always present; the rest is null when Bungie leaves it out.
 */
public record ActivityDetails(
        String instanceId,
        Instant period,
        Long directorActivityHash,
        Long referenceId,
        Integer mode,
        List<Integer> modes,
        Boolean isPrivate) {
}
