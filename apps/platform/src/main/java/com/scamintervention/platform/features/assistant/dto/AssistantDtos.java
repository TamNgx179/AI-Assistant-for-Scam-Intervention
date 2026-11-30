package com.scamintervention.platform.features.assistant.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the assistant API (P19). */
public final class AssistantDtos {

    private AssistantDtos() {
    }

    /** {@code text}: 1-1000 characters after trimming (checked by the service). */
    public record AskRequest(@NotNull UUID clientMessageId, @Size(max = 4000) String text) {
    }

    /**
     * {@code role} USER or ASSISTANT. Answers carry {@code fallback} (written by the platform because
     * the AI gave no usable answer) and {@code suggestions}; questions carry {@code clientMessageId}.
     */
    public record MessageResponse(UUID id, long seq, String role, String text, boolean fallback, List<String> suggestions,
            UUID clientMessageId, Instant createdAt) {
    }

    public record ExchangeResponse(MessageResponse question, MessageResponse answer) {
    }

    /** Oldest first within the page; {@code hasOlder} when more exist before the first item. */
    public record HistoryPage(List<MessageResponse> items, boolean hasOlder) {
    }
}
