package com.scamintervention.platform.features.auth.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * A fresh token pair. Clients keep the refresh token in secure storage (Keychain / Keystore via
 * expo-secure-store) and the access token in memory only.
 */
public record TokenResponse(
        String tokenType,
        String accessToken,
        long accessTokenExpiresIn,
        String refreshToken,
        Instant refreshTokenExpiresAt,
        UserSummary user) {

    public record UserSummary(UUID id, String displayName, String email, boolean emailVerified, String username,
            String accountNumber, String role) {
        @Override
        public String toString() {
            return "UserSummary[id=" + id + ", role=" + role + "]";
        }
    }

    @Override
    public String toString() {
        return "TokenResponse[user=" + user + ", tokens=***]";
    }
}
