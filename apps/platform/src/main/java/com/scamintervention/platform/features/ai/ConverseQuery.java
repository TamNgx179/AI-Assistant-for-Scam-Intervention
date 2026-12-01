package com.scamintervention.platform.features.ai;

import java.util.List;

/**
 * The user's answer to turn {@code turnSeq}; {@code history} holds earlier turns, oldest first.
 * {@code holdReason} (P21) is the platform's hold reason name, or null when unknown.
 */
public record ConverseQuery(String transferId, int turnSeq, List<PastTurn> history, String answer, String holdReason) {

    public ConverseQuery {
        history = List.copyOf(history);
    }

    public ConverseQuery(String transferId, int turnSeq, List<PastTurn> history, String answer) {
        this(transferId, turnSeq, history, answer, null);
    }
}
