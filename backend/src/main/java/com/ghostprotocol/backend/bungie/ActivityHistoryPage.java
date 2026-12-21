package com.ghostprotocol.backend.bungie;

import java.util.List;

/**
 * One page of a character's history. end means Bungie has no more; an empty
 * list alone does not, since every item on a page may have been skipped.
 */
public record ActivityHistoryPage(List<HistoryActivity> activities, boolean end) {
}
