package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.DisplayName;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Email;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.StrongPassword;

/**
 * Sign-up body. Unknown fields such as {@code role} or {@code balance} are ignored on purpose: a
 * client can never choose its role or balance.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RegisterRequest(
        @NotNull @Email String email,
        @NotNull @StrongPassword String password,
        @NotNull @DisplayName String displayName) {

    @Override
    public String toString() {
        return "RegisterRequest[password=***]";
    }
}
