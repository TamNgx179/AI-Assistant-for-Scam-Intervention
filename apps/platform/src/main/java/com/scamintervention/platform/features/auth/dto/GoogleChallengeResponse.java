package com.scamintervention.platform.features.auth.dto;

import java.time.Instant;
import java.util.UUID;

/** A one-time nonce the app passes to Google Sign-In; Google copies it into the ID token. */
public record GoogleChallengeResponse(UUID challengeId, String nonce, Instant expiresAt) {

    @Override
    public String toString() {
        return "GoogleChallengeResponse[challengeId=" + challengeId + ", nonce=***]";
    }
}
