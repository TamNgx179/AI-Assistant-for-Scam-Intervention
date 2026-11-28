package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Email;

/** Asks for a password-reset code; the answer is the same whether or not the email has an account. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PasswordOtpRequest(@NotNull @Email String email) {

    @Override
    public String toString() {
        return "PasswordOtpRequest[email=***]";
    }
}
