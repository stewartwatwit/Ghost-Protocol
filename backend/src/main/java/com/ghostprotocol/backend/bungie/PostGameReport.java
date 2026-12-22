package com.ghostprotocol.backend.bungie;

import java.util.List;

/** One activity's post-game carnage report. */
public record PostGameReport(
        ActivityDetails activity,
        Boolean activityWasStartedFromBeginning,
        List<ReportParticipant> players) {
}
