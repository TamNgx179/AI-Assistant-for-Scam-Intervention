package com.scamintervention.platform.features.session;

import java.time.Duration;

/** Rule 36 of docs/spec.md as a pure function, so it is tested without Redis. */
final class SessionFreshness {

    private SessionFreshness() {
    }

    /**
     * A score is fresh when it is at most {@code freshFor} old and was computed from a batch at or
     * after the last strong event (a paste, the app going to the background, a call): otherwise it
     * does not know about what the user just did.
     */
    static boolean isFresh(long scoredAtMs, long scoredSeq, long strongSeq, long nowMs, Duration freshFor) {
        long age = nowMs - scoredAtMs;
        return age >= 0 && age <= freshFor.toMillis() && scoredSeq >= strongSeq;
    }
}
