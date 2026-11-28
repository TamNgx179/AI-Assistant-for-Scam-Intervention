package com.scamintervention.platform.features.ai;

import java.util.List;

/** The user's answer to turn {@code turnSeq}; {@code history} holds earlier turns, oldest first. */
public record ConverseQuery(String transferId, int turnSeq, List<PastTurn> history, String answer) {

    public ConverseQuery {
        history = List.copyOf(history);
    }
}
