package com.scamintervention.platform.features.ai;

/**
 * Outcome of one AI call: a value, or the reason there is none. Callers treat every
 * {@link Fallback} as "hold"; nothing here is ever thrown at them.
 */
public sealed interface AiResult<T> {

    record Ok<T>(T value) implements AiResult<T> {
    }

    record Fallback<T>(Reason reason) implements AiResult<T> {
    }

    enum Reason {
        /** No answer within the call's deadline; a later answer is discarded. */
        TIMEOUT,
        /** ai-service not reachable. */
        UNAVAILABLE,
        /** Breaker open after repeated failures: the call was not sent. */
        CIRCUIT_OPEN,
        /** Too many AI calls in flight: the call was not sent. */
        BULKHEAD_FULL,
        /** Answer missing a required value or carrying an unknown one. */
        INVALID_RESPONSE,
        /** Any other failure. */
        ERROR
    }
}
