package com.scamintervention.platform.features.ai;

import java.util.List;

/**
 * Recent text of a 1-1 chat, analyzed for one protected member (P18). {@code conversationRef} is an
 * opaque value, never a user or account id; lines are already masked and oldest first.
 */
public record ConversationQuery(String conversationRef, List<ChatLine> lines) {

    public ConversationQuery {
        lines = List.copyOf(lines);
    }
}
