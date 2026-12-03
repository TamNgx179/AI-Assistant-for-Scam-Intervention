package com.scamintervention.platform.features.ai;

import java.util.List;

/**
 * A checked assistant answer: at most 2 000 characters, at most 3 short suggestions. {@code source}
 * (P29): PRESET, LLM or FALLBACK as ai-service said, empty when it did not say.
 * P29 addendum (check mode): {@code questionId}, {@code question} and {@code questionRedFlag} (YES / NO)
 * are the next check question, empty when there is none; {@code classified} is the typed answer read as
 * YES / NO / UNSURE, empty after a button. In check mode the answer (the bridge) may be empty.
 */
public record AssistantReply(String answer, List<String> suggestions, String source, String questionId, String question,
        String questionRedFlag, String classified) {

    public static final int MAX_ANSWER = 2000;
    public static final int MAX_SUGGESTIONS = 3;
    public static final int MAX_SUGGESTION = 80;
    public static final int MAX_QUESTION = 300;

    public AssistantReply {
        suggestions = List.copyOf(suggestions);
        source = source == null ? "" : source;
        questionId = questionId == null ? "" : questionId;
        question = question == null ? "" : question;
        questionRedFlag = questionRedFlag == null ? "" : questionRedFlag;
        classified = classified == null ? "" : classified;
    }

    public AssistantReply(String answer, List<String> suggestions, String source) {
        this(answer, suggestions, source, "", "", "", "");
    }

    public AssistantReply(String answer, List<String> suggestions) {
        this(answer, suggestions, "");
    }
}