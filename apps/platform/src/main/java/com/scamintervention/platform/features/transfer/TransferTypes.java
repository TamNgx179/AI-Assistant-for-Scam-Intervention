package com.scamintervention.platform.features.transfer;

/** Value types of a transfer, shared by the entity, the service and the API. */
public final class TransferTypes {

    private TransferTypes() {
    }

    public enum Status {
        ASSESSING,
        HELD,
        RELEASED,
        CANCELLED,
        EXPIRED;

        public boolean isFinal() {
            return this == RELEASED || this == CANCELLED || this == EXPIRED;
        }
    }

    /** Green: released by rule; red: held by rule; grey: decided by the AI's Assess. */
    public enum Lane {
        GREEN,
        GREY,
        RED
    }

    public enum HoldReason {
        /** The fixed rules found a clear sign of pressure. */
        RULES,
        /** Assess answered MEDIUM / HIGH or asked to interrupt. */
        AI_RISK,
        /** Assess failed (timeout, error, breaker open, bulkhead full, invalid answer). */
        AI_UNAVAILABLE,
        /** Redis was unusable, so the AI was not called (its quota cannot be checked). */
        REDIS_DEGRADED,
        /** The session the app named scored this transfer's context as risky (docs/spec.md rule 36). */
        SESSION_RISK,
        /** The sender's chat with the recipient was analyzed as risky for the sender (P18). */
        CHAT_RISK,
        /** P29: the risk score reached HIGH (docs/spec.md rule 75). */
        RISK_SCORE_HIGH,
        /** P29: the risk score reached WARN and no valid assistant chat came before the PIN (rule 75). */
        RISK_SCORE_WARN
    }

    /** Who asks the verification questions (P14): the AI, or the platform's fixed questions. */
    public enum HoldMode {
        AI,
        SCRIPTED
    }

    public enum Direction {
        OUT,
        IN
    }
}
