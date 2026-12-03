package com.scamintervention.platform.features.transfer.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * {@code POST /v1/transfers/precheck} (P28a, docs/spec.md rule 64): the same inputs as a new
 * transfer, without PIN, note or Idempotency-Key. Nothing is written and the AI is not called.
 */
public final class PrecheckDtos {

    private PrecheckDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PrecheckRequest(
            @NotBlank @Size(max = 200) String recipient,
            @NotNull Long amountMinor,
            @NotNull @Valid SignalsDto signals,
            UUID sessionId) {

        @Override
        public String toString() {
            return "PrecheckRequest[recipient=***, amountMinor=" + amountMinor + "]";
        }
    }

    /**
     * {@code pause}: show "Khoan đã" before the PIN. {@code reasons}: at most two facts the user can
     * recognise (CALL_ACTIVE, NEW_RECIPIENT, DRAINS_BALANCE, LARGE_AMOUNT, ACCOUNT_PASTED, CHAT_RISK,
     * UNUSUAL_ACTIVITY), never a threshold or a weight. {@code question}: one scenario question.
     */
    public record PrecheckResponse(boolean pause, List<String> reasons, Question question) {

        public static PrecheckResponse none() {
            return new PrecheckResponse(false, List.of(), null);
        }
    }

    public record Question(String id, String text) {
    }
}
