package com.scamintervention.platform.features.ai;

/** One earlier message of the assistant chat, already masked. */
public record AssistantTurn(boolean fromUser, String text) {
}
