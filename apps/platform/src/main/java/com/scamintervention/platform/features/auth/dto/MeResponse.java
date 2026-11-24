package com.scamintervention.platform.features.auth.dto;

import java.util.UUID;

import com.scamintervention.platform.features.auth.AccountNumbers;
import com.scamintervention.platform.features.auth.schema.UserEntity;

/**
 * The caller's own profile. {@code qrPayload} is the string the app draws as "my QR": it carries
 * this user's unique account number, so scanning it can only ever resolve to this user.
 */
public record MeResponse(
        UUID id,
        String email,
        boolean emailVerified,
        String displayName,
        String username,
        boolean usernameRequired,
        String accountNumber,
        String qrPayload,
        long balanceMinor,
        boolean hasPassword,
        boolean googleLinked) {

    public static MeResponse of(UserEntity user) {
        return new MeResponse(user.getId(), user.getEmail(), user.getEmailVerifiedAt() != null, user.getDisplayName(),
                user.getUsername(), user.getUsername() == null, user.getAccountNumber(),
                AccountNumbers.qrPayload(user.getAccountNumber()), user.getBalanceMinor(),
                user.getPasswordHash() != null, user.getGoogleSub() != null);
    }

    @Override
    public String toString() {
        return "MeResponse[id=" + id + "]";
    }
}
