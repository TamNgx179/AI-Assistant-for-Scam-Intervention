package com.scamintervention.platform.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Platform policy settings under {@code app.*}, validated at startup: a wrong value stops the
 * process instead of silently weakening a safeguard. Defaults live in application.yml.
 */
@ConfigurationProperties("app")
@Validated
public record AppProperties(@Valid @NotNull Ai ai, @Valid @NotNull Auth auth) {

    /** Calls to ai-service (docs/architecture.md, "Bảo vệ đường quyết định"). */
    public record Ai(
            @Valid @NotNull Deadlines deadlines,
            @Valid @NotNull CircuitBreaker circuitBreaker,
            @Valid @NotNull Bulkhead bulkhead) {
    }

    /** Per-call gRPC deadlines; a late answer is discarded and treated as a timeout. */
    public record Deadlines(
            @NotNull @DurationMin(millis = 1) Duration scoreSession,
            @NotNull @DurationMin(millis = 1) Duration assess,
            @NotNull @DurationMin(millis = 1) Duration converse) {
    }

    /**
     * One breaker per operation. A call counts as slow above {@code slowCallPercentOfDeadline}
     * percent of that operation's own deadline.
     */
    public record CircuitBreaker(
            @Min(1) int slidingWindowSize,
            @Min(1) @Max(100) int failureRateThreshold,
            @Min(1) @Max(100) int slowCallRateThreshold,
            @Min(1) @Max(100) int slowCallPercentOfDeadline,
            @NotNull @DurationMin(millis = 1) Duration waitInOpenState,
            @Min(1) int permittedCallsInHalfOpenState) {
    }

    /** Shared limit on concurrent AI calls; a call over the limit fails at once, it never waits. */
    public record Bulkhead(@Min(1) int maxConcurrentCalls) {
    }

    /**
     * Phone + password authentication (P4). {@code jwtSecret} is checked for presence and length
     * by StartupChecks (env JWT_SECRET) before this binds; secrets are masked in toString.
     */
    public record Auth(
            String jwtSecret,
            @NotNull @DurationMin(seconds = 30) Duration accessTokenTtl,
            @NotNull @DurationMin(minutes = 1) Duration refreshTokenTtl,
            @Min(0) long initialBalanceMinor,
            @Valid @NotNull Lockout lockout,
            @Valid @NotNull RateLimit rateLimit,
            @Valid @NotNull Reviewer reviewer) {

        @Override
        public String toString() {
            return "Auth[accessTokenTtl=" + accessTokenTtl + ", refreshTokenTtl=" + refreshTokenTtl
                    + ", initialBalanceMinor=" + initialBalanceMinor + ", lockout=" + lockout
                    + ", rateLimit=" + rateLimit + ", jwtSecret=***, reviewer=" + reviewer + "]";
        }
    }

    /** Consecutive failed logins per phone number before it is locked, and for how long. */
    public record Lockout(@Min(1) int maxFailures, @NotNull @DurationMin(seconds = 1) Duration duration) {
    }

    /** Fixed-window limits; every limit counts requests per {@code window}. */
    public record RateLimit(
            @NotNull @DurationMin(seconds = 1) Duration window,
            @Min(1) int registerPerIp,
            @Min(1) int loginPerPhone,
            @Min(1) int loginPerIp,
            @Min(1) int refreshPerUser) {
    }

    /** Seeded REVIEWER account; both blank means no reviewer is created. */
    public record Reviewer(String phone, String password) {

        public boolean configured() {
            return phone != null && !phone.isBlank() && password != null && !password.isBlank();
        }

        @Override
        public String toString() {
            return "Reviewer[configured=" + configured() + "]";
        }
    }
}
