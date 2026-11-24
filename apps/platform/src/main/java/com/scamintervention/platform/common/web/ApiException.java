package com.scamintervention.platform.common.web;

import java.time.Duration;
import java.util.Optional;

import org.springframework.http.HttpStatus;

/**
 * A business error with a stable {@code code}, rendered by {@link ProblemDetailsAdvice} as
 * problem+json. {@code retryAfter}, when present, becomes the {@code Retry-After} header.
 * The detail must never contain secrets or personal data.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Duration retryAfter;

    public ApiException(HttpStatus status, String code, String detail) {
        this(status, code, detail, null);
    }

    public ApiException(HttpStatus status, String code, String detail, Duration retryAfter) {
        super(detail, null, false, false);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }

    /** Whole seconds, at least 1, as {@code Retry-After} requires. */
    static long retryAfterSeconds(Duration retryAfter) {
        long millis = Math.max(retryAfter.toMillis(), 1);
        return (millis + 999) / 1000;
    }
}
