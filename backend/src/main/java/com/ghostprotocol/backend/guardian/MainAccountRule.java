package com.ghostprotocol.backend.guardian;

import java.util.List;
import java.util.function.Predicate;

/**
 * Which linked account is the main one: the isCrossSavePrimary-flagged item
 * wins; with none flagged, a lone item is main by default; otherwise no
 * main is resolved, per API_FEASIBILITY.md section 2's design decision.
 * Shared by the sync (Bungie cards) and the profile read (saved accounts).
 */
final class MainAccountRule {

    private MainAccountRule() {
    }

    static <T> T resolve(List<T> items, Predicate<T> isFlaggedPrimary) {
        List<T> flagged = items.stream().filter(isFlaggedPrimary).toList();
        if (flagged.size() == 1) {
            return flagged.get(0);
        }
        if (flagged.isEmpty() && items.size() == 1) {
            return items.get(0);
        }
        return null;
    }
}
