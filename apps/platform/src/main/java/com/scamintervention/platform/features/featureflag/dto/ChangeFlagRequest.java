package com.scamintervention.platform.features.featureflag.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Switch a flag. {@code expectedVersion} is the version the admin saw, so a change made meanwhile by
 * someone else is refused instead of overwritten. The reason (3–200 characters after trimming) is
 * kept in the history and checked by the service.
 */
public record ChangeFlagRequest(@NotNull Boolean enabled, @NotNull @Min(0) Long expectedVersion, String reason) {

    @Override
    public String toString() {
        return "ChangeFlagRequest[enabled=" + enabled + ", expectedVersion=" + expectedVersion + "]";
    }
}
