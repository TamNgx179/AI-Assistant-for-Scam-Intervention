package com.scamintervention.platform.features.ai;

/**
 * The platform's only door to ai-service. Implementations never throw because of the AI:
 * every failure comes back as {@link AiResult.Fallback} so callers can fail closed (hold).
 */
public interface AiRiskPort {

    AiResult<SessionScore> scoreSession(ScoreSessionQuery query);

    AiResult<Assessment> assess(AssessQuery query);

    AiResult<ConverseReply> converse(ConverseQuery query);

    /**
     * Background chat analysis (P18). The default answers "unavailable" so implementations without
     * chat support stay valid; the platform then leaves the stored chat risk unchanged.
     */
    default AiResult<ConversationRisk> analyzeConversation(ConversationQuery query) {
        return new AiResult.Fallback<>(AiResult.Reason.UNAVAILABLE);
    }

    /**
     * One answer of the in-app safety assistant (P19). The default answers "unavailable"; the
     * platform then writes its own topic answer.
     */
    default AiResult<AssistantReply> assistantChat(AssistantQuery query) {
        return new AiResult.Fallback<>(AiResult.Reason.UNAVAILABLE);
    }

    /**
     * Makes one throwaway call with a generous deadline so the first real call does not pay for the
     * cold start (class loading, HTTP/2 handshake, JIT). Never throws and never touches the circuit
     * breakers. The default does nothing, for implementations with nothing to warm.
     */
    default void warmUp() {
    }
}
