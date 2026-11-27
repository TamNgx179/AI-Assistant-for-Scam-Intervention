package com.scamintervention.platform.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** Rule 6 / EC-9: 1 s, 2 s, 4 s … never more than the cap, even after many failures. */
class OutboxBackoffTest {

    @Test
    void doublesFromOneSecondAndStopsAtTheCap() {
        Duration initial = Duration.ofSeconds(1);
        Duration max = Duration.ofSeconds(60);

        assertThat(OutboxEventEntity.backoff(1, initial, max)).isEqualTo(Duration.ofSeconds(1));
        assertThat(OutboxEventEntity.backoff(2, initial, max)).isEqualTo(Duration.ofSeconds(2));
        assertThat(OutboxEventEntity.backoff(3, initial, max)).isEqualTo(Duration.ofSeconds(4));
        assertThat(OutboxEventEntity.backoff(6, initial, max)).isEqualTo(Duration.ofSeconds(32));
        assertThat(OutboxEventEntity.backoff(7, initial, max)).isEqualTo(Duration.ofSeconds(60));
        assertThat(OutboxEventEntity.backoff(1_000, initial, max)).isEqualTo(Duration.ofSeconds(60));
    }
}
