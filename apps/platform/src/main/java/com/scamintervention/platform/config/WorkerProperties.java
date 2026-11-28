package com.scamintervention.platform.config;

import java.time.Duration;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Worker settings are separate so other AppProperties constructors remain compatible. */
@ConfigurationProperties("app.worker")
@Validated
public record WorkerProperties(@Min(1) @Max(2) int consumers, boolean jobsEnabled,
        @NotNull @DurationMin(millis=1) Duration retryDelay) { }
