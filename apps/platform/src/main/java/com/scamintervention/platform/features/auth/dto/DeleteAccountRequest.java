package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Confirms a deletion: the password for an account that has one, otherwise the account's username
 * (or email when it has no username) typed again.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeleteAccountRequest(@Size(max = 200) String password, @Size(max = 254) String confirmation) {

    @Override
    public String toString() {
        return "DeleteAccountRequest[***]";
    }
}
