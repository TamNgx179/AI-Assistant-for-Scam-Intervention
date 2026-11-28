package com.scamintervention.platform.features.ai;

/**
 * The platform's only door to ai-service. Implementations never throw because of the AI:
 * every failure comes back as {@link AiResult.Fallback} so callers can fail closed (hold).
 */
public interface AiRiskPort {

    AiResult<SessionScore> scoreSession(ScoreSessionQuery query);

    AiResult<Assessment> assess(AssessQuery query);

    AiResult<ConverseReply> converse(ConverseQuery query);
}
