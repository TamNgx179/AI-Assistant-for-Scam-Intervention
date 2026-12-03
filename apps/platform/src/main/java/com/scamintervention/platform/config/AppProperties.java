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
public record AppProperties(@Valid @NotNull Ai ai, @Valid @NotNull Auth auth, @Valid @NotNull Mail mail,
        @Valid @NotNull Push push, @Valid @NotNull Outbox outbox, @Valid @NotNull Transfer transfer,
        @Valid @NotNull Session session, @Valid @NotNull Chat chat, @Valid @NotNull Assistant assistant,
        @Valid @NotNull RiskScore riskScore) {
    /**
     * P29 log-odds scorecard (docs/spec.md rules 71-79): {@code logit = intercept + sum of weights},
     * {@code p = 1 / (1 + e^-logit)}. Correlated signals share a group whose total is capped. WARN from
     * {@code warnAt}, HIGH from {@code highAt}. A WARN / HIGH precheck lives {@code precheckTtl}; its
     * assistant chat allows {@code chatPerHour} messages per user and hour.
     */
    public record RiskScore(
            @jakarta.validation.constraints.DecimalMax("0.0") double intercept,
            @jakarta.validation.constraints.DecimalMin("0.01") @jakarta.validation.constraints.DecimalMax("0.99") double warnAt,
            @jakarta.validation.constraints.DecimalMin("0.01") @jakarta.validation.constraints.DecimalMax("0.99") double highAt,
            @NotNull @DurationMin(minutes = 1) Duration precheckTtl,
            @Min(1) int chatPerHour,
            @Valid @NotNull Caps caps,
            @Valid @NotNull Weights weights,
            @Valid @NotNull Triggers triggers) {
    }

    /** Upper bound of each correlated group's total, so related signals are not counted twice. */
    public record Caps(@jakarta.validation.constraints.DecimalMin("0.0") double call,
            @jakarta.validation.constraints.DecimalMin("0.0") double control,
            @jakarta.validation.constraints.DecimalMin("0.0") double clumsy) {
    }

    /** ln(likelihood ratio) of each signal; research priors until real outcomes are available. */
    public record Weights(double callActive, double callNewRecipient, double sensitiveInCall, double newRecipient,
            double screenSharedEarlier, double remoteAccess, double drainsBalance, double largeShare,
            double rapidNewPayees, double appSwitching, double amountEdits, double hesitation, double accountPasted,
            double night) {
    }

    /** When a counted or ratio signal is present. */
    public record Triggers(
            @jakarta.validation.constraints.DecimalMin("0.1") @jakarta.validation.constraints.DecimalMax("1.0") double drainsRatio,
            @jakarta.validation.constraints.DecimalMin("0.1") @jakarta.validation.constraints.DecimalMax("1.0") double largeShareRatio,
            @Min(1) int backgroundCount, @Min(1) int amountEdits, @Min(1000) long dwellMs, @Min(1) int backtracks,
            @NotNull @DurationMin(minutes = 1) Duration rapidWindow) {
    }


    /**
     * In-app safety assistant (P19, api only). Each user may ask {@code messagesPerMinute} questions a
     * minute and {@code messagesPerDay} a day; the AI gets the new question plus at most
     * {@code historyTurns} earlier messages, all masked.
     */
    public record Assistant(@Min(1) int messagesPerMinute, @Min(1) int messagesPerDay, @Min(0) @Max(20) int historyTurns) {
    }

    /**
     * 1-1 chat (P18, api only). Sending is limited per user; analysis of recent text runs in the
     * background at most once per {@code analysisDebounce} per conversation and {@code analysesPerDay}
     * per conversation, on {@code executorThreads} threads with {@code executorQueue} waiting jobs
     * (a full queue drops the job). A MEDIUM result counts for transfers for {@code mediumFreshFor}.
     */
    public record Chat(
            @Min(1) int messagesPerMinute,
            @Min(1) int imagesPerWindow,
            @NotNull @DurationMin(seconds = 1) Duration imageWindow,
            @NotNull @DurationMin(millis = 100) Duration analysisDebounce,
            @Min(1) int analysesPerDay,
            @Min(1) @Max(50) int analysisLines,
            @Min(1) @Max(64) int executorThreads,
            @Min(1) @Max(10000) int executorQueue,
            @NotNull @DurationMin(minutes = 1) Duration mediumFreshFor) {
    }

    /**
     * Transfers (P12). Amounts are in dong. The rule thresholds implement docs/spec.md rule 4; the
     * green lane accepts at most {@code greenAmountRatio} times the sender's baseline (median of the
     * last {@code baselineSize} released transfers, cached {@code baselineTtl}).
     */
    public record Transfer(
            @Min(1) long minAmountMinor,
            @Min(1) long maxAmountMinor,
            @NotNull @DurationMin(minutes = 1) Duration holdTtl,
            @Min(1) int createPerUser,
            @NotNull @DurationMin(minutes = 1) Duration idempotencyTtl,
            @Min(1) @Max(1000) int baselineSize,
            @NotNull @DurationMin(seconds = 1) Duration baselineTtl,
            @Min(0) long fastConfirmMs,
            @Min(1) int backgroundCountHold,
            @Min(1) int confirmAttemptsHold,
            @jakarta.validation.constraints.DecimalMin("1.0") double amountVsBaselineHold,
            @jakarta.validation.constraints.DecimalMin("0.1") double greenAmountRatio) {
    }

    /**
     * Behaviour sessions (P13, api only). A session lives {@code ttl} after its last accepted batch.
     * Scoring runs in the background: at most one call per {@code scoreDebounce}, {@code maxScoresPerSession}
     * per session, on {@code executorThreads} threads with {@code executorQueue} waiting jobs (a full
     * queue drops the job). A score is "fresh" for {@code freshFor}. Batch size and value ranges are
     * part of the API contract (SessionLimits), like the ranges of SignalsDto.
     */
    public record Session(
            @NotNull @DurationMin(minutes = 1) Duration ttl,
            @Min(10) @Max(1000) int keptEvents,
            @NotNull @DurationMin(millis = 100) Duration scoreDebounce,
            @Min(1) int maxScoresPerSession,
            @Min(1) @Max(256) int executorThreads,
            @Min(1) @Max(10000) int executorQueue,
            @NotNull @DurationMin(millis = 100) Duration freshFor,
            @Min(1) int openPerUserPerMinute,
            @Min(1) int batchesPerSessionPerMinute) {
    }
    /**
     * Transactional outbox publisher (P11, api only). Every {@code pollInterval} it sends up to
     * {@code batchSize} due rows and waits at most {@code confirmTimeout} for the broker's confirms;
     * a failed row is retried after {@code initialBackoff}, doubled each time, capped at
     * {@code maxBackoff}. {@code enabled=false} stops the scheduled loop (tests drive it by hand).
     */
    public record Outbox(
            boolean enabled,
            @NotNull @DurationMin(millis = 10) Duration pollInterval,
            @Min(1) @Max(500) int batchSize,
            @NotNull @DurationMin(millis = 100) Duration confirmTimeout,
            @NotNull @DurationMin(millis = 1) Duration initialBackoff,
            @NotNull @DurationMin(millis = 1) Duration maxBackoff) {
    }

    /**
     * Push notifications (P6). {@code provider} is {@code log} (development: written to the log) or
     * {@code fcm} (FCM HTTP v1, worker only; StartupChecks requires the project id and a readable
     * service account file). Retries: {@code maxRetries} after the first try, waiting
     * {@code retryInitialDelay} doubled each time, or the server's Retry-After up to {@code maxRetryAfter}.
     */
    public record Push(
            @NotNull String provider,
            String firebaseProjectId,
            String serviceAccountFile,
            @NotNull String fcmBaseUrl,
            boolean fcmValidateOnly,
            @NotNull @DurationMin(millis = 100) Duration requestTimeout,
            @Min(0) @Max(10) int maxRetries,
            @NotNull @DurationMin(millis = 1) Duration retryInitialDelay,
            @NotNull @DurationMin(millis = 1) Duration maxRetryAfter,
            @NotNull @DurationMin(minutes = 1) Duration dedupTtl,
            @Min(1) @Max(100) int maxDevicesPerUser,
            @Min(1) int testPerUser) {
        @Override
        public String toString() {
            return "Push[provider=" + provider + ", firebaseProjectId=" + firebaseProjectId
                    + ", serviceAccountFile=" + (serviceAccountFile == null || serviceAccountFile.isBlank() ? "unset" : "set")
                    + ", validateOnly=" + fcmValidateOnly + "]";
        }
    }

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
            @NotNull @DurationMin(millis = 1) Duration converse,
            @NotNull @DurationMin(millis = 1) Duration assistant) {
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

    /**
     * Limits on concurrent AI calls; a call over the limit fails at once, it never waits. The slow
     * assistant calls (P19) have their own limit so they can never use up the transfer decisions' share.
     */
    public record Bulkhead(@Min(1) int maxConcurrentCalls, @Min(1) int assistantConcurrentCalls) {
    }

    /**
     * Email + password and Google authentication (P4c). {@code jwtSecret} is checked for presence
     * and length by StartupChecks (env JWT_SECRET) before this binds; secrets are masked in toString.
     */
    public record Auth(
            String jwtSecret,
            @NotNull @DurationMin(seconds = 30) Duration accessTokenTtl,
            @NotNull @DurationMin(minutes = 1) Duration refreshTokenTtl,
            @Min(0) long initialBalanceMinor,
            @Valid @NotNull Lockout lockout,
            @Valid @NotNull RateLimit rateLimit,
            @Valid @NotNull StaffAccount reviewer,
            @Valid @NotNull StaffAccount admin,
            @Valid @NotNull Otp otp,
            @Valid @NotNull Google google,
            boolean webCookieSecure) {

        @Override
        public String toString() {
            return "Auth[accessTokenTtl=" + accessTokenTtl + ", refreshTokenTtl=" + refreshTokenTtl
                    + ", initialBalanceMinor=" + initialBalanceMinor + ", lockout=" + lockout
                    + ", rateLimit=" + rateLimit + ", jwtSecret=***, reviewer=" + reviewer + ", admin=" + admin
                    + ", otp=" + otp + ", google=" + google + "]";
        }
    }

    /** Consecutive failed logins per email before it is locked, and for how long. */
    public record Lockout(@Min(1) int maxFailures, @NotNull @DurationMin(seconds = 1) Duration duration) {
    }

    /** Fixed-window limits; every limit counts requests per {@code window}. */
    public record RateLimit(
            @NotNull @DurationMin(seconds = 1) Duration window,
            @Min(1) int registerPerIp,
            @Min(1) int loginPerEmail,
            @Min(1) int loginPerIp,
            @Min(1) int refreshPerUser,
            @Min(1) int otpPerIp,
            @Min(1) int otpPerEmail,
            @NotNull @DurationMin(seconds = 1) Duration otpEmailWindow,
            @Min(1) int resetPerIp,
            @Min(1) int googlePerIp,
            @Min(1) int lookupPerUser,
            @Min(1) int payeeCreatePerUser,
            @Min(1) int usernameCheckPerIp,
            @Min(1) int searchPerUser,
            @Min(1) int accountSecurityPerUser,
            @Min(1) int flagChangePerAdmin,
            @NotNull @DurationMin(seconds = 1) Duration accountSecurityWindow) {
    }

    /** Password-reset codes sent by email. */
    public record Otp(
            @NotNull @DurationMin(minutes = 1) Duration ttl,
            @Min(1) int maxAttempts,
            @NotNull Duration resendCooldown,
            @Min(1) int maxPerDay) {
    }

    /**
     * Google sign-in. {@code webClientId} (env GOOGLE_WEB_CLIENT_ID) is the ID token audience and is
     * required for the api role (StartupChecks). {@code allowedClientIds} are the iOS/Android client
     * ids accepted as {@code azp}. Client ids are not secrets.
     */
    public record Google(
            String webClientId,
            java.util.List<String> allowedClientIds,
            @NotNull String jwkSetUri,
            @NotNull @DurationMin(seconds = 30) Duration challengeTtl) {
    }

    /** A seeded console account (REVIEWER or ADMIN); both blank means it is not created. */
    public record StaffAccount(String email, String password) {

        public boolean configured() {
            return email != null && !email.isBlank() && password != null && !password.isBlank();
        }

        @Override
        public String toString() {
            return "StaffAccount[configured=" + configured() + "]";
        }
    }

    /**
     * Outgoing mail. {@code provider} is {@code log} (development: mail written to the log) or
     * {@code brevo} (HTTPS API, no SMTP). The Brevo key is a secret and is masked in toString.
     */
    public record Mail(@NotNull String provider, String from, String brevoApiKey, @NotNull String brevoBaseUrl) {

        @Override
        public String toString() {
            return "Mail[provider=" + provider + ", brevoApiKey=***]";
        }
    }
}
