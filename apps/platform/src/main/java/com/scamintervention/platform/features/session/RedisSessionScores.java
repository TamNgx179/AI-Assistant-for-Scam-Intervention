package com.scamintervention.platform.features.session;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.RiskLevel;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("api")
class RedisSessionScores implements SessionScores {

    private static final Logger log = LoggerFactory.getLogger(RedisSessionScores.class);

    private final SessionStore store;
    private final AppProperties.Session config;
    private final MeterRegistry meters;
    private final Clock clock = Clock.systemUTC();

    RedisSessionScores(SessionStore store, AppProperties properties, MeterRegistry meters) {
        this.store = store;
        this.config = properties.session();
        this.meters = meters;
    }

    @Override
    public Lookup lookup(UUID userId, UUID sessionId) {
        Optional<SessionStore.Stored> stored;
        try {
            stored = store.lookup(sessionId);
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=session_lookup error={}", e.getClass().getSimpleName());
            return new NoScore(NoScore.Reason.REDIS_UNAVAILABLE);
        }
        if (stored.isEmpty()) {
            return new NoScore(NoScore.Reason.SESSION_GONE);
        }
        if (!userId.toString().equals(stored.get().owner())) {
            return new NotOwned();
        }
        SessionStore.Snapshot snapshot = stored.get().snapshot();
        if (snapshot == null) {
            return new NoScore(NoScore.Reason.NOT_SCORED_YET);
        }
        long now = clock.millis();
        Timer.builder("session_score_age_seconds").description("Age of the session score when a transfer was created")
                .register(meters).record(Duration.ofMillis(Math.max(0, now - snapshot.scoredAt())));
        RiskLevel level = RiskLevel.valueOf(snapshot.level());
        boolean fresh = SessionFreshness.isFresh(snapshot.scoredAt(), snapshot.seq(), stored.get().strongSeq(), now,
                config.freshFor());
        return new Score(level, snapshot.interrupt(), Optional.ofNullable(snapshot.question()), fresh);
    }
}
