package com.scamintervention.platform.features.ai;

import java.util.List;

/**
 * A question for the safety assistant (P19). {@code userRef} is opaque (not a user or account id);
 * {@code message} and {@code history} (oldest first) are masked. Nothing about the user's account,
 * transfers, chats or the platform's detection rules is ever part of it.
 */
public record AssistantQuery(String userRef, String message, List<AssistantTurn> history) {

    public AssistantQuery {
        history = List.copyOf(history);
    }
}
