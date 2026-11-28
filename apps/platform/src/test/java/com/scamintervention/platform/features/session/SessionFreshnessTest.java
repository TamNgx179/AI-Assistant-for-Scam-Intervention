package com.scamintervention.platform.features.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** docs/spec.md rule 36: a score is fresh for 5 s and only if it saw the last strong event. */
class SessionFreshnessTest {

    static final Duration FIVE = Duration.ofSeconds(5);

    @Test
    void aRecentScoreThatSawTheLastStrongEventIsFresh() {
        assertThat(SessionFreshness.isFresh(10_000, 4, 4, 12_000, FIVE)).isTrue();
        assertThat(SessionFreshness.isFresh(10_000, 5, 4, 15_000, FIVE)).as("exactly 5 s old").isTrue();
        assertThat(SessionFreshness.isFresh(10_000, 0, 0, 10_000, FIVE)).as("no strong event ever").isTrue();
    }

    @Test
    void aScoreOlderThanFiveSecondsIsStale() {
        assertThat(SessionFreshness.isFresh(10_000, 4, 4, 15_001, FIVE)).isFalse();
    }

    @Test
    void aScoreOlderThanTheLastStrongEventIsStaleEvenWhenRecent() {
        assertThat(SessionFreshness.isFresh(10_000, 3, 4, 10_100, FIVE)).isFalse();
    }

    @Test
    void aScoreFromTheFutureIsNotTrusted() {
        assertThat(SessionFreshness.isFresh(20_000, 4, 4, 10_000, FIVE)).isFalse();
    }
}
