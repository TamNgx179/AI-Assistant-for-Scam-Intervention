package com.scamintervention.platform.features.transfer.dto;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A new transfer. {@code recipient} is what lookup accepts (username, @username, 10-digit account
 * number or our QR payload). {@code amountMinor} is in dong; its range is configuration and is
 * checked by the service. {@code sessionId} is accepted now and used from P13.
 * {@code pauseAnswer} (P28a, docs/spec.md rule 65) is present when the user went through the
 * "Khoan đã" pause: YES / NO to its question, or SKIPPED; such a transfer is never released at creation.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateTransferRequest(
        @NotBlank @Size(max = 200) String recipient,
        @NotNull Long amountMinor,
        @Size(max = 140, message = "NOTE_TOO_LONG") String note,
        @NotNull @Valid SignalsDto signals,
        UUID sessionId,
        @NotNull @jakarta.validation.constraints.Pattern(regexp = "[0-9]{6}") String pin,
        @jakarta.validation.constraints.Pattern(regexp = "YES|NO|SKIPPED") String pauseAnswer) {

    @Override
    public String toString() {
        return "CreateTransferRequest[recipient=***, amountMinor=" + amountMinor + ", note=***, pauseAnswer=" + pauseAnswer + "]";
    }
}
