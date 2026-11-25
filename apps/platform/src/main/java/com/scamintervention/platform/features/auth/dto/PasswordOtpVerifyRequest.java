package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Email;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.OtpCode;

/** Checks the emailed code before the app asks for the new password; the code is not used up. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PasswordOtpVerifyRequest(@NotNull @Email String email, @NotNull @OtpCode String otp) {

    @Override
    public String toString() {
        return "PasswordOtpVerifyRequest[otp=***]";
    }
}
