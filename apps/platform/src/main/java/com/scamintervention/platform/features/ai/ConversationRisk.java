package com.scamintervention.platform.features.ai;

import java.util.List;

/** The AI's view of a chat for the protected member. Reason codes are internal, never shown. */
public record ConversationRisk(RiskLevel riskLevel, List<String> reasonCodes) {

    public ConversationRisk {
        reasonCodes = List.copyOf(reasonCodes);
    }
}
