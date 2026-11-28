package com.scamintervention.platform.features.session;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.AiResult;
import com.scamintervention.platform.features.ai.AiRiskPort;
import com.scamintervention.platform.features.ai.ScoreSessionQuery;
import com.scamintervention.platform.features.ai.SessionScore;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.jvm.ExecutorServiceMetrics;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Scores sessions in the background. A batch asks for a job; Redis decides whether it may run
 * (3 s apart, at most 20 per session). Jobs run on a bounded pool: when its queue is full the job
 * is dropped, never run on the request thread and never allowed to grow memory. The next batch
 * asks again. The AI answer is stored only if no score covering a later batch exists.
 */
@Service
@Profile("api")
class SessionScoringService {

    private static final Logger log = LoggerFactory.getLogger(SessionScoringService.class);

    private final SessionStore store;
    private final AiRiskPort ai;
    private final MeterRegistry meters;
    private final ThreadPoolExecutor executor;
    private final Clock clock = Clock.systemUTC();

    SessionScoringService(SessionStore store, AiRiskPort ai, AppProperties properties, MeterRegistry meters) {
        this.store = store;
        this.ai = ai;
        this.meters = meters;
        AppProperties.Session config = properties.session();
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(config.executorThreads(), config.executorThreads(), 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(config.executorQueue()), r -> {
                    Thread t = new Thread(r, "session-scoring-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());
        ExecutorServiceMetrics.monitor(meters, executor, "session-scoring");
    }

    /** Never throws: a failure here must not fail the signal batch that triggered it. */
    void maybeScore(UUID sessionId) {
        try {
            SessionStore.Claim claim = store.claimScore(sessionId);
            switch (claim) {
                case CLAIMED -> submit(sessionId);
                case DEBOUNCED -> count("debounced");
                case CAPPED -> count("capped");
                case NO_SESSION -> {
                }
            }
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=session_scoring error={}", e.getClass().getSimpleName());
            count("error");
        }
    }

    private void submit(UUID sessionId) {
        try {
            executor.execute(() -> run(sessionId));
        } catch (RejectedExecutionException e) {
            meters.counter("session_scoring_dropped_total").increment();
            try {
                store.releaseScore(sessionId);
            } catch (RuntimeException ignored) {
                // The slot stays used; the cap of 20 bounds the loss.
            }
        }
    }

    private void run(UUID sessionId) {
        try {
            var scorable = store.readForScoring(sessionId);
            if (scorable.isEmpty()) {
                return;
            }
            AiResult<SessionScore> result = ai.scoreSession(new ScoreSessionQuery(sessionId.toString(), null, null,
                    scorable.get().events(), scorable.get().lastSeq()));
            switch (result) {
                case AiResult.Ok<SessionScore> ok -> {
                    SessionScore s = ok.value();
                    store.writeSnapshot(sessionId, new SessionStore.Snapshot(s.riskLevel().name(), s.pressureSignals(),
                            s.interrupt(), s.firstQuestion().orElse(null), clock.millis(), scorable.get().lastSeq()));
                    count("ok");
                }
                case AiResult.Fallback<SessionScore> fallback -> count("fallback");
            }
        } catch (RuntimeException e) {
            log.warn("session_scoring_failed error={}", e.getClass().getSimpleName());
            count("error");
        }
    }

    private void count(String result) {
        meters.counter("session_scoring_total", "result", result).increment();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}