package com.scamintervention.platform.features.ai;

import java.time.Duration;

import com.scamintervention.platform.config.AppProperties;

/** Builds {@link AppProperties.Ai} for adapter tests, starting from the production defaults. */
final class TestAiConfig {

    Duration scoreSession = Duration.ofMillis(300);
    Duration assess = Duration.ofMillis(800);
    Duration converse = Duration.ofSeconds(4);
    Duration assistant = Duration.ofSeconds(8);
    int window = 20;
    int failureRate = 50;
    int slowRate = 80;
    int slowPercent = 80;
    Duration waitInOpen = Duration.ofSeconds(30);
    int halfOpenCalls = 3;
    int bulkhead = 20;
    int assistantBulkhead = 10;

    AppProperties.Ai build() {
        return new AppProperties.Ai(
                new AppProperties.Deadlines(scoreSession, assess, converse, assistant),
                new AppProperties.CircuitBreaker(window, failureRate, slowRate, slowPercent, waitInOpen, halfOpenCalls),
                new AppProperties.Bulkhead(bulkhead, assistantBulkhead));
    }

    /** Property values equal to application.yml's app.ai defaults, for Spring context tests. */
    static final String[] DEFAULT_PROPERTIES = {
        "app.ai.deadlines.score-session=300ms",
        "app.ai.deadlines.assess=800ms",
        "app.ai.deadlines.converse=4s",
        "app.ai.deadlines.assistant=8s",
        "app.ai.circuit-breaker.sliding-window-size=20",
        "app.ai.circuit-breaker.failure-rate-threshold=50",
        "app.ai.circuit-breaker.slow-call-rate-threshold=80",
        "app.ai.circuit-breaker.slow-call-percent-of-deadline=80",
        "app.ai.circuit-breaker.wait-in-open-state=30s",
        "app.ai.circuit-breaker.permitted-calls-in-half-open-state=3",
        "app.ai.bulkhead.max-concurrent-calls=20",
        "app.ai.bulkhead.assistant-concurrent-calls=10"
    };
}
