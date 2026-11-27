package com.scamintervention.platform.features.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.session.dto.SessionResponses;
import com.scamintervention.platform.features.session.dto.SignalBatchRequest;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Opens sessions and takes signal batches. The signal path does only Redis work and returns; the
 * AI is called later by {@link SessionScoringService} on another thread, so a slow or broken AI
 * cannot slow a batch down (docs/spec.md rule 31, target p95 under 30 ms).
 */
@Service
@Profile("api")
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final Duration RATE_WINDOW = Duration.ofMinutes(1);

    private final SessionStore store;
    private final SessionScoringService scoring;
    private final RedisRateLimiter rateLimiter;
    private final AppProperties.Session config;
    private final MeterRegistry meters;
    private final Timer signalTimer;
    private final Clock clock = Clock.systemUTC();

    SessionService(SessionStore store, SessionScoringService scoring, RedisRateLimiter rateLimiter,
            AppProperties properties, MeterRegistry meters) {
        this.store = store;
        this.scoring = scoring;
        this.rateLimiter = rateLimiter;
        this.config = properties.session();
        this.meters = meters;
        this.signalTimer = Timer.builder("session_signal_seconds").description("Time to take one signal batch")
                .publishPercentiles(0.5, 0.95).register(meters);
    }

    /** Starts a session. If Redis is down the id is still returned: the app keeps working, signals just score nothing. */
    public SessionResponses.Opened open(UUID userId) {
        rateLimiter.hit("session-open", userId.toString(), config.openPerUserPerMinute(), RATE_WINDOW).ifPresent(wait -> {
            count("rate_limited_open");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        try {
            store.open(id, userId, now);
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=session_open error={}", e.getClass().getSimpleName());
        }
        return new SessionResponses.Opened(id, now.plus(config.ttl()));
    }

    public SessionResponses.Signalled signal(UUID userId, UUID sessionId, SignalBatchRequest request) {
        return signalTimer.record(() -> doSignal(userId, sessionId, request));
    }

    private SessionResponses.Signalled doSignal(UUID userId, UUID sessionId, SignalBatchRequest request) {
        rateLimiter.hit("session-signals", userId + ":" + sessionId, config.batchesPerSessionPerMinute(), RATE_WINDOW)
                .ifPresent(wait -> {
                    count("rate_limited");
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.",
                            wait);
                });
        List<String> kept = new ArrayList<>();
        boolean strong = false;
        for (SignalBatchRequest.Event event : request.events()) {
            if (!SessionLimits.EVENT_TYPES.contains(event.type())) {
                continue;
            }
            kept.add(store.eventJson(event.type(), event.atMs(), event.values()));
            strong |= SessionLimits.STRONG_TYPES.contains(event.type());
        }
        SessionStore.Ingested ingested;
        try {
            ingested = store.ingest(sessionId, userId, request.seq(), kept, strong);
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=session_signal error={}", e.getClass().getSimpleName());
            count("degraded");
            return new SessionResponses.Signalled(false, SessionResponses.Risk.UNKNOWN);
        }
        switch (ingested.status()) {
            case NOT_FOUND -> {
                count("invalid_seq_or_owner");
                throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session not found or expired.");
            }
            case DUPLICATE -> {
                count("duplicate");
                return new SessionResponses.Signalled(false, risk(ingested.riskJson()));
            }
            case ACCEPTED -> {
                count("accepted");
                if (!kept.isEmpty()) {
                    scoring.maybeScore(sessionId);
                }
                return new SessionResponses.Signalled(true, risk(ingested.riskJson()));
            }
        }
        throw new IllegalStateException("unreachable");
    }

    private SessionResponses.Risk risk(String json) {
        try {
            SessionStore.Snapshot s = store.parseSnapshot(json);
            if (s == null) {
                return SessionResponses.Risk.UNKNOWN;
            }
            return new SessionResponses.Risk(s.level(), s.interrupt(), s.interrupt() ? s.question() : null,
                    Instant.ofEpochMilli(s.scoredAt()), s.seq());
        } catch (RuntimeException e) {
            log.warn("session_snapshot_unreadable error={}", e.getClass().getSimpleName());
            return SessionResponses.Risk.UNKNOWN;
        }
    }

    private void count(String result) {
        meters.counter("session_signal_batches_total", "result", result).increment();
    }
}