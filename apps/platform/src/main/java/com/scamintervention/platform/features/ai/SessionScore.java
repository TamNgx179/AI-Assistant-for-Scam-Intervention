package com.scamintervention.platform.features.ai;

import java.util.List;
import java.util.Optional;

/** AI view of a session. {@code firstQuestion} is present whenever {@code interrupt} is true. */
public record SessionScore(RiskLevel riskLevel, List<String> pressureSignals, boolean interrupt, Optional<String> firstQuestion) {

    public SessionScore {
        pressureSignals = List.copyOf(pressureSignals);
    }
}
