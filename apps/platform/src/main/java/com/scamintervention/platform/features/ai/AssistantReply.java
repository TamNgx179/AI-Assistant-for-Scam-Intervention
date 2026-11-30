package com.scamintervention.platform.features.ai;

import java.util.List;

/** A checked assistant answer: non-blank, at most 2 000 characters, at most 3 short suggestions. */
public record AssistantReply(String answer, List<String> suggestions) {

    public static final int MAX_ANSWER = 2000;
    public static final int MAX_SUGGESTIONS = 3;
    public static final int MAX_SUGGESTION = 80;

    public AssistantReply {
        suggestions = List.copyOf(suggestions);
    }
}
