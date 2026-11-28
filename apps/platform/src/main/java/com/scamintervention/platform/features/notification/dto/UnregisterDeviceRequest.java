package com.scamintervention.platform.features.notification.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UnregisterDeviceRequest(
        @NotNull(message = "DEVICE_TOKEN_INVALID") @Pattern(regexp = DeviceConstraints.TOKEN, message = "DEVICE_TOKEN_INVALID") String token) {

    @Override
    public String toString() {
        return "UnregisterDeviceRequest[token=***]";
    }
}
