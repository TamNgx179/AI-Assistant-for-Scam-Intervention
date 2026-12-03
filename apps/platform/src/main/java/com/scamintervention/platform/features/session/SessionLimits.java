package com.scamintervention.platform.features.session;

import java.util.Set;

/**
 * The API contract of a signal batch: what may be sent and in which ranges. Operational limits
 * (TTL, debounce, executor size...) are configuration under {@code app.session}; these are not,
 * because the app and ai-service rely on them (like the ranges of the transfer signals).
 */
public final class SessionLimits {

    public static final int MAX_EVENTS_PER_BATCH = 50;
    public static final int MAX_VALUES_PER_EVENT = 5;
    public static final long MAX_AT_MS = 86_400_000L;
    public static final long MAX_VALUE = 1_000_000_000L;
    public static final String VALUE_KEY = "[a-z_]{1,24}";

    /** Event types the app may send (docs/architecture.md, ai-service-handoff.md). Anything else is dropped. */
    public static final Set<String> EVENT_TYPES = Set.of("screen_view", "field_paste", "amount_edit", "payee_change",
            "app_background", "app_foreground", "call_active", "confirm_tap", "idle",
            // P28a (docs/spec.md rule 70): screen shared / recorded, and a PIN or OTP screen opened during a call.
            "screen_captured_on", "screen_captured_off", "sensitive_screen_in_call");

    /** A batch containing one of these is a strong signal: a score older than it is stale (rule 36). */
    public static final Set<String> STRONG_TYPES = Set.of("field_paste", "app_background", "call_active",
            "screen_captured_on", "sensitive_screen_in_call");

    private SessionLimits() {
    }
}
