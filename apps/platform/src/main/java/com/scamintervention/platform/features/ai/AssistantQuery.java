package com.scamintervention.platform.features.ai;

import java.util.List;

/**
 * A question for the safety assistant (P19). {@code userRef} is opaque (not a user or account id);
 * {@code message} and {@code history} (oldest first) are masked. Nothing about the user's account,
 * transfers, chats or the platform's detection rules is ever part of it.
 * P29: in a transfer precheck {@code contextCodes} are the precheck's reason codes (codes only, never
 * amounts or names), {@code precheckRef} its opaque id, and {@code opening} starts the conversation.
 * P29 addendum: {@code checkMode} means the assistant asks fixed check questions; {@code askedIds}
 * are the questions asked so far and {@code choice} the button answer (YES / NO / UNSURE, or empty
 * when the user typed {@code message}).
 */
public record AssistantQuery(String userRef, String message, List<AssistantTurn> history, List<String> contextCodes,
        String precheckRef, boolean opening, boolean checkMode, List<String> askedIds, String choice) {

    public AssistantQuery {
        history = List.copyOf(history);
        contextCodes = List.copyOf(contextCodes);
        askedIds = List.copyOf(askedIds);
        precheckRef = precheckRef == null ? "" : precheckRef;
        choice = choice == null ? "" : choice;
    }

    /** The general assistant (P19): no precheck context. */
    public AssistantQuery(String userRef, String message, List<AssistantTurn> history) {
        this(userRef, message, history, List.of(), "", false, false, List.of(), "");
    }
}