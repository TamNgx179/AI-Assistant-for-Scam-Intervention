package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The refresh token of the session to end (its whole family is revoked). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LogoutRequest(@NotBlank @Size(max = 128) String refreshToken) {

    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=***]";
    }
}
