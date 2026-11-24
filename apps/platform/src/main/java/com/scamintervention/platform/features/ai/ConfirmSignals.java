package com.scamintervention.platform.features.ai;

/** Behaviour summary captured when the user taps "confirm". */
public record ConfirmSignals(long timeToConfirmMs, boolean accountPasted, int backgroundCount, int confirmTapCount) {
}
