package com.scamintervention.platform.features.ai;

import java.util.Map;

/** One app behaviour event: metadata only, never typed text. */
public record BehaviourEvent(String type, long atMs, Map<String, Long> values) {

    public BehaviourEvent {
        values = values == null ? Map.of() : Map.copyOf(values);
    }
}
