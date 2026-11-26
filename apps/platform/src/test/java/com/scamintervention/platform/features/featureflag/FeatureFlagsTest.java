package com.scamintervention.platform.features.featureflag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagEntity;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** Rule 5 / 6 / EC-8: snapshot age, defaults, unknown rows and a failing database. */
class FeatureFlagsTest {

    /** Only {@code findAll} is used by FeatureFlags; everything else is unreachable here. */
    private static FeatureFlagRepository repository(List<FeatureFlagEntity> rows, AtomicInteger reads, boolean[] fail) {
        return (FeatureFlagRepository) java.lang.reflect.Proxy.newProxyInstance(FeatureFlagRepository.class.getClassLoader(),
                new Class<?>[] {FeatureFlagRepository.class}, (proxy, method, args) -> {
                    if (method.getName().equals("findAll") && (args == null || args.length == 0)) {
                        reads.incrementAndGet();
                        if (fail[0]) {
                            throw new DataAccessResourceFailureException("database down");
                        }
                        return new ArrayList<>(rows);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-11-26T10:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void readsOncePerFiveSecondsAndUsesDefaultsForMissingAndIgnoresUnknownRows() {
        List<FeatureFlagEntity> rows = new ArrayList<>(List.of(
                new FeatureFlagEntity("RECIPIENT_SEARCH", false, Instant.now()),
                new FeatureFlagEntity("SOMETHING_REMOVED", false, Instant.now())));
        AtomicInteger reads = new AtomicInteger();
        MovableClock clock = new MovableClock();
        FeatureFlags flags = new FeatureFlags(repository(rows, reads, new boolean[] {false}), new SimpleMeterRegistry(), clock);

        assertThat(flags.isEnabled(Feature.RECIPIENT_SEARCH)).isFalse();
        assertThat(flags.isEnabled(Feature.REGISTRATION)).as("no row: enum default").isTrue();
        assertThat(flags.all()).hasSize(Feature.values().length).containsEntry(Feature.RECIPIENT_SEARCH, false);
        assertThat(reads).hasValue(1);

        rows.set(0, new FeatureFlagEntity("RECIPIENT_SEARCH", true, Instant.now()));
        clock.now = clock.now.plus(Duration.ofSeconds(4));
        assertThat(flags.isEnabled(Feature.RECIPIENT_SEARCH)).as("snapshot still fresh").isFalse();
        clock.now = clock.now.plus(Duration.ofSeconds(1));
        assertThat(flags.isEnabled(Feature.RECIPIENT_SEARCH)).as("5 s old: reloaded").isTrue();
        assertThat(reads).hasValue(2);
    }

    @Test
    void aFailingReloadKeepsTheLastStateAndCountsTheFailure() {
        boolean[] fail = {false};
        AtomicInteger reads = new AtomicInteger();
        MovableClock clock = new MovableClock();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        FeatureFlags flags = new FeatureFlags(
                repository(List.of(new FeatureFlagEntity("AVATAR_UPLOAD", false, Instant.now())), reads, fail), meters, clock);
        assertThat(flags.isEnabled(Feature.AVATAR_UPLOAD)).isFalse();

        fail[0] = true;
        clock.now = clock.now.plus(Duration.ofSeconds(6));

        assertThat(flags.isEnabled(Feature.AVATAR_UPLOAD)).isFalse();
        assertThat(meters.get("feature_flag_refresh_failures_total").counter().count()).isEqualTo(1.0);
        assertThat(flags.isEnabled(Feature.AVATAR_UPLOAD)).as("no retry storm within MAX_AGE").isFalse();
        assertThat(reads).hasValue(2);
    }

    @Test
    void aDatabaseDownBeforeTheFirstLoadMeansDefaults() {
        FeatureFlags flags = new FeatureFlags(repository(List.of(), new AtomicInteger(), new boolean[] {true}),
                new SimpleMeterRegistry(), new MovableClock());

        assertThat(flags.isEnabled(Feature.REGISTRATION)).isTrue();
    }

    @Test
    void requireThrowsFeatureDisabledWithTheKey() {
        FeatureFlags flags = new FeatureFlags(
                repository(List.of(new FeatureFlagEntity("QR_SCAN", false, Instant.now())), new AtomicInteger(),
                        new boolean[] {false}), new SimpleMeterRegistry(), new MovableClock());

        assertThatThrownBy(() -> flags.require(Feature.QR_SCAN)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.code()).isEqualTo("FEATURE_DISABLED");
            assertThat(e.status().value()).isEqualTo(403);
            assertThat(e.properties()).containsEntry("feature", "QR_SCAN");
        });
        flags.require(Feature.REGISTRATION);
    }
}
