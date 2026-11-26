package com.scamintervention.platform.features.featureflag.dto;

import java.time.Instant;

/** One line of the flag history, newest first. */
public record FlagChangeResponse(String key, boolean enabled, String reason, String actorEmail, Instant changedAt) {
}
