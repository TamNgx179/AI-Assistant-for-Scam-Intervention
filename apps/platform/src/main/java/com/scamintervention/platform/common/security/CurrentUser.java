package com.scamintervention.platform.common.security;

import java.util.UUID;

/**
 * The authenticated caller, taken from the verified access token. Declare it as a controller
 * parameter; the user id never comes from a request body.
 */
public record CurrentUser(UUID id, Role role) {
}
