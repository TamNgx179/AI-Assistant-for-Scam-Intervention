package com.scamintervention.platform.features.payee.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.DisplayName;

/**
 * {@code recipient}: a username (with or without {@code @}), a 10-digit account number or the
 * recipient's QR payload. {@code nickname} is optional.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreatePayeeRequest(
        @NotBlank @Size(max = 200) String recipient,
        @DisplayName(message = "PAYEE_NAME_INVALID") String nickname) {

    @Override
    public String toString() {
        return "CreatePayeeRequest[recipient=***]";
    }
}
