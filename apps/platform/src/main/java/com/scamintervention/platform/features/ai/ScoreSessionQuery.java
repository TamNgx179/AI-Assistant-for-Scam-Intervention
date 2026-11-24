package com.scamintervention.platform.features.ai;

import java.util.List;

/** Background scoring of a live session. {@code isNewPayee}/{@code amountVsBaseline} may be null (unknown). */
public record ScoreSessionQuery(
        String sessionId, Boolean isNewPayee, Double amountVsBaseline, List<BehaviourEvent> events, long lastSeq) {

    public ScoreSessionQuery {
        events = List.copyOf(events);
    }
}
