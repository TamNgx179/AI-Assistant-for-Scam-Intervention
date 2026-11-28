package com.scamintervention.platform.features.auth.dto;

/**
 * Whether a username can be taken right now. {@code reason} is null when available, else INVALID
 * (format), RESERVED (looks like the app or its staff) or TAKEN (in use or held after a change).
 */
public record UsernameAvailability(String username, boolean available, String reason) {
}
