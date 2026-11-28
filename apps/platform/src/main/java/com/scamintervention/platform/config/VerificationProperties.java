package com.scamintervention.platform.config;

import java.time.Duration;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** PIN and held-transfer verification policies, validated before startup. */
@ConfigurationProperties("app")
@Validated
public record VerificationProperties(@Valid @NotNull Pin pin, @Valid @NotNull Dialogue transfer) {
    public record Pin(@Min(1) int maxFailures,
            @NotNull @DurationMin(seconds = 1) Duration lockDuration) { }

    public record Dialogue(@Min(1) int answersPerUser, @Min(2) @Max(6) int maxTurns,
            @NotNull @DurationMin(seconds = 1) Duration scriptedReleaseDelay,
            @NotNull @DurationMin(seconds = 5) Duration turnReclaimAfter,
            @NotNull @DurationMin(millis = 1) Duration duplicateAnswerWait) { }
}
