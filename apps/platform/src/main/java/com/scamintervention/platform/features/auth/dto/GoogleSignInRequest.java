package com.scamintervention.platform.features.auth.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The challenge from {@code /google/start} and the Google ID token the app received. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GoogleSignInRequest(@NotNull UUID challengeId, @NotBlank @Size(max = 4096) String idToken) {

    @Override
    public String toString() {
        return "GoogleSignInRequest[challengeId=" + challengeId + ", idToken=***]";
    }
}
