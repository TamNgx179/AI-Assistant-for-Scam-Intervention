package com.scamintervention.platform.features.notification.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * {@code token}: the FCM registration token, 1-4096 printable ASCII characters without spaces.
 * {@code platform}: {@code ANDROID} or {@code IOS}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RegisterDeviceRequest(
        @NotNull(message = "DEVICE_TOKEN_INVALID") @Pattern(regexp = DeviceConstraints.TOKEN, message = "DEVICE_TOKEN_INVALID") String token,
        @NotNull(message = "PLATFORM_INVALID") @Pattern(regexp = "ANDROID|IOS", message = "PLATFORM_INVALID") String platform) {

    @Override
    public String toString() {
        return "RegisterDeviceRequest[platform=" + platform + ", token=***]";
    }
}
