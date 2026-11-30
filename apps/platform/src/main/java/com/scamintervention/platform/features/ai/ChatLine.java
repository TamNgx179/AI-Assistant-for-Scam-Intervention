package com.scamintervention.platform.features.ai;

/** One masked chat line for {@link AiRiskPort#analyzeConversation}: who wrote it, the text, when. */
public record ChatLine(boolean fromProtectedMember, String text, long atMs) {
}
