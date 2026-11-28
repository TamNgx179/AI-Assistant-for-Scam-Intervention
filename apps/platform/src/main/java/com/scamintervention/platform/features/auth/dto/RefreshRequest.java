package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A refresh token as issued (43 base64url characters); a wrong format is a 401, not a 400. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RefreshRequest(@NotBlank @Size(max = 128) String refreshToken) {

    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=***]";
    }
}
