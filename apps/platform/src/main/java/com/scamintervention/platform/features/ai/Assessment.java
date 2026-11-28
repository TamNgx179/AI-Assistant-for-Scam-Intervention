package com.scamintervention.platform.features.ai;

import java.util.List;
import java.util.Optional;

/** AI view of a transfer at confirm time. {@code firstQuestion} is present whenever {@code interrupt} is true. */
public record Assessment(RiskLevel riskLevel, boolean interrupt, Optional<String> firstQuestion, List<String> reasonCodes) {

    public Assessment {
        reasonCodes = List.copyOf(reasonCodes);
    }
}
