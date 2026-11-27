package com.scamintervention.platform.features.session;

import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.features.ai.RiskLevel;

/**
 * What the transfer feature may know about a session: whose it is and its newest score. It is the
 * only door into {@code features.session}; the transfer code never sees Redis keys.
 *
 * <p>Nothing here throws because of Redis. A session that cannot be read, has expired or was never
 * scored is {@link NoScore}: the transfer is then decided without a session score, never refused.
 * Only a session that is verifiably someone else's is {@link NotOwned}.
 */
public interface SessionScores {

    Lookup lookup(UUID userId, UUID sessionId);

    sealed interface Lookup permits NotOwned, NoScore, Score {
    }

    /** The session exists and belongs to another user. */
    record NotOwned() implements Lookup {
    }

    /** No usable score: unknown or expired session, nothing scored yet, or Redis unavailable. */
    record NoScore(Reason reason) implements Lookup {
        public enum Reason { SESSION_GONE, NOT_SCORED_YET, REDIS_UNAVAILABLE }
    }

    /**
     * The newest score. {@code fresh} is true when it is recent enough (docs/spec.md rule 36) to
     * count towards releasing a transfer; a stale score can still hold one.
     */
    record Score(RiskLevel level, boolean interrupt, Optional<String> firstQuestion, boolean fresh) implements Lookup {
    }
}
