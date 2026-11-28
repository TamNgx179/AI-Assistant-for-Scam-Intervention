package com.scamintervention.platform.features.featureflag.dto;

import java.time.Instant;

/** A flag as the console shows it. {@code updatedBy} is the email of the last admin who switched it, or null. */
public record FlagResponse(String key, String title, String description, boolean enabled, long version,
        Instant updatedAt, String updatedBy) {
}
