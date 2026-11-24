package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Email;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.OtpCode;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.StrongPassword;

/** Sets a new password with the emailed code; the new password is validated before the code is checked. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PasswordResetRequest(
        @NotNull @Email String email,
        @NotNull @OtpCode String otp,
        @NotNull @StrongPassword String newPassword) {

    @Override
    public String toString() {
        return "PasswordResetRequest[otp=***, newPassword=***]";
    }
}
