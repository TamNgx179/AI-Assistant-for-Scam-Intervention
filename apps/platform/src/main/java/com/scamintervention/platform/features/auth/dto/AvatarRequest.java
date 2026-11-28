package com.scamintervention.platform.features.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A JPEG or PNG picture, base64; 1 MB of image is about 1.4 MB of base64. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AvatarRequest(@NotBlank @Size(max = 1_400_000) String imageBase64) {

    @Override
    public String toString() {
        return "AvatarRequest[" + (imageBase64 == null ? 0 : imageBase64.length()) + " chars]";
    }
}
