package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Login body. Only presence and a sane size are checked here: a malformed number or a password
 * that breaks the sign-up policy simply fails as INVALID_CREDENTIALS, revealing nothing.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LoginRequest(
        @NotBlank @Size(max = 20) String phone,
        @NotBlank @Size(max = 256) String password) {

    @Override
    public String toString() {
        return "LoginRequest[password=***]";
    }
}
