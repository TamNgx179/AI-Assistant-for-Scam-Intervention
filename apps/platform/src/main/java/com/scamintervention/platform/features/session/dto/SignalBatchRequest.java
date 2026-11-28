package com.scamintervention.platform.features.session.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.session.SessionLimits;

/**
 * A batch of behaviour events. {@code seq} increases with every batch of a session. Events carry a
 * type, a time and a few small numbers: there is no field that could hold typed text, and any
 * unknown JSON field is ignored, so none reaches Redis or the AI.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SignalBatchRequest(
        @NotNull @Min(1) Long seq,
        @NotNull @Size(min = 1, max = SessionLimits.MAX_EVENTS_PER_BATCH) List<@NotNull @Valid Event> events) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Event(
            @NotBlank @Size(max = 32) String type,
            @NotNull @Min(0) @Max(SessionLimits.MAX_AT_MS) Long atMs,
            @Size(max = SessionLimits.MAX_VALUES_PER_EVENT) Map<
                    @NotNull @Pattern(regexp = SessionLimits.VALUE_KEY) String,
                    @NotNull @Min(-SessionLimits.MAX_VALUE) @Max(SessionLimits.MAX_VALUE) Long> values) {
    }
}
