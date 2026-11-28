package com.scamintervention.platform.features.session.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Bodies of the two session endpoints. */
public final class SessionResponses {

    private SessionResponses() {
    }

    public record Opened(UUID sessionId, Instant expiresAt) {
    }

    /**
     * The newest score the platform has. {@code level} is {@code UNKNOWN} when nothing was scored yet
     * or Redis is unavailable. {@code firstQuestion} is present only when {@code interrupt} is true.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Risk(String level, boolean interrupt, String firstQuestion, Instant scoredAt, Long seq) {

        public static final Risk UNKNOWN = new Risk("UNKNOWN", false, null, null, null);
    }

    /** {@code accepted=false}: the batch was not stored (repeated or out-of-order {@code seq}, or Redis down). */
    public record Signalled(boolean accepted, Risk risk) {
    }
}
