package com.scamintervention.platform.features.ai;

/** Scoring at confirm time. {@code amountMinor} is in dong; {@code amountVsBaseline} may be null. */
public record AssessQuery(
        String transferId, long amountMinor, boolean isNewPayee, Double amountVsBaseline, ConfirmSignals signals, String note) {
}
