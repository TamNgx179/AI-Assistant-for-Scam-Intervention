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
     * UNUSUAL_ACTIVITY and the P29 score codes), never a threshold or a weight. {@code question}: one
     * scenario question.
     * P29 (docs/spec.md rules 71-77): {@code level} NONE / WARN / HIGH of the risk score, {@code score}
     * its value rounded to 2 decimals, {@code topReasons} at most two score codes, and
     * {@code precheckId} (WARN / HIGH only) the precheck the assistant chat and the transfer refer to.
     */
    public record PrecheckResponse(boolean pause, List<String> reasons, Question question, String level, double score,
            List<String> topReasons, UUID precheckId) {

        /** The P28a part only: no score. */
        public PrecheckResponse(boolean pause, List<String> reasons, Question question) {
            this(pause, reasons, question, "NONE", 0, List.of(), null);
        }

        public static PrecheckResponse none() {
            return new PrecheckResponse(false, List.of(), null);
        }

        public PrecheckResponse withScore(String level, double score, List<String> topReasons, UUID precheckId) {
            return new PrecheckResponse(pause, reasons, question, level, score, List.copyOf(topReasons), precheckId);
        }
    }

    public record Question(String id, String text) {
    }

    /**
     * {@code POST /v1/transfers/precheck/{id}/assistant} (P29 addendum): the assistant asks. No body
     * opens the check (greeting and question 1, or the pending question again). {@code choice} answers the
     * pending question with a button (YES / NO / UNSURE); {@code message} answers it in the user's own
     * words (read by the AI as YES / NO / UNSURE, UNSURE when unclear).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PrecheckChatRequest(@Size(max = 500) String message,
            @jakarta.validation.constraints.Pattern(regexp = "YES|NO|UNSURE") String choice) {

        @Override
        public String toString() {
            return "PrecheckChatRequest[choice=" + choice + ", message=redacted]";
        }
    }

    /** The question being asked: its text, 1-based number and how many are asked in all. */
    public record CheckQuestion(String id, String text, int number, int total) {
    }

    /**
     * One step of the check. {@code answer}: the greeting or a short bridge (may be empty).
     * {@code question}: the next question, null once the check is finished. {@code verdict}: RED_FLAG,
     * UNSURE or OK once finished, computed by the server. {@code answered}: questions answered so far.
     * {@code source}: PRESET, LLM, FALLBACK (ai-service) or PLATFORM (ai-service unreachable).
     */
    public record PrecheckChatResponse(String answer, CheckQuestion question, String verdict, int answered, String source,
            boolean fallback) {
    }
}
