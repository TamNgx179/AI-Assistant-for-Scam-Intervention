package com.scamintervention.platform.features.featureflag;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagEntity;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Current state of every {@link Feature}, read by the api and the worker. Each process keeps a
 * snapshot and reloads it from PostgreSQL when it is older than {@link #MAX_AGE}, so a change made
 * on one api instance reaches every other instance within that time without another service. If a
 * reload fails the previous snapshot stays in use (enum defaults before the first load).
 */
@Component
public class FeatureFlags {

    static final Duration MAX_AGE = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(FeatureFlags.class);

    private record Snapshot(Map<Feature, Boolean> states, Instant loadedAt) {
    }

    private final FeatureFlagRepository flags;
    private final Counter refreshFailures;
    private final Clock clock;
    private volatile Snapshot snapshot;

    @Autowired
    FeatureFlags(FeatureFlagRepository flags, MeterRegistry meters) {
        this(flags, meters, Clock.systemUTC());
    }

    FeatureFlags(FeatureFlagRepository flags, MeterRegistry meters, Clock clock) {
        this.flags = flags;
        this.refreshFailures = Counter.builder("feature_flag_refresh_failures_total")
                .description("Feature flag reloads that failed and kept the previous snapshot")
                .register(meters);
        this.clock = clock;
    }

    public boolean isEnabled(Feature feature) {
        return current().getOrDefault(feature, feature.defaultEnabled());
    }

    /** Every flag with its state, in enum order. */
    public Map<Feature, Boolean> all() {
        Map<Feature, Boolean> states = current();
        Map<Feature, Boolean> result = new EnumMap<>(Feature.class);
        for (Feature feature : Feature.values()) {
            result.put(feature, states.getOrDefault(feature, feature.defaultEnabled()));
        }
        return result;
    }

    /** Throws 403 {@code FEATURE_DISABLED} (with the flag key) when the feature is switched off. */
    public void require(Feature feature) {
        if (!isEnabled(feature)) {
            log.info("feature_disabled feature={}", feature);
            throw disabled(feature);
        }
    }

    public static ApiException disabled(Feature feature) {
        return new ApiException(HttpStatus.FORBIDDEN, "FEATURE_DISABLED", "This feature is switched off for now.")
                .withProperty("feature", feature.name());
    }

    /** Drops the snapshot so the next read reloads it (called after a change on this instance). */
    void invalidate() {
        snapshot = null;
    }

    private Map<Feature, Boolean> current() {
        Snapshot cached = snapshot;
        Instant now = clock.instant();
        if (cached != null && cached.loadedAt().plus(MAX_AGE).isAfter(now)) {
            return cached.states();
        }
        try {
            Map<Feature, Boolean> states = new EnumMap<>(Feature.class);
            for (FeatureFlagEntity row : flags.findAll()) {
                Feature.parse(row.getKey()).ifPresent(feature -> states.put(feature, row.isEnabled()));
            }
            Map<Feature, Boolean> loaded = Map.copyOf(states);
            snapshot = new Snapshot(loaded, now);
            return loaded;
        } catch (RuntimeException failure) {
            refreshFailures.increment();
            log.warn("feature_flag_refresh_failed error={}", failure.getClass().getSimpleName());
            if (cached != null) {
                // Keep serving the last known state and try again after another MAX_AGE.
                snapshot = new Snapshot(cached.states(), now);
                return cached.states();
            }
            return Map.of();
        }
    }
}
