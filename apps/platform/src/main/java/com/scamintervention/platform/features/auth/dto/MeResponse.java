package com.scamintervention.platform.features.auth.dto;

import java.time.Instant;
import java.util.UUID;

import com.scamintervention.platform.features.auth.AccountNumbers;
import com.scamintervention.platform.features.auth.AvatarUrls;
import com.scamintervention.platform.features.auth.schema.UserEntity;

/**
 * The caller's own profile. {@code qrPayload} is the string the app draws as "my QR": it carries
 * this user's unique account number, so scanning it can only ever resolve to this user.
 * {@code usernameChangeAvailableAt} is when the username may next be changed (null: now).
 */
public record MeResponse(
        UUID id,
        String email,
        boolean emailVerified,
        String username,
        boolean usernameRequired,
        Instant usernameChangeAvailableAt,
        String avatarUrl,
        String accountNumber,
        String qrPayload,
        long balanceMinor,
        boolean hasPassword,
        boolean googleLinked,
        boolean pinSet) {

    /** Minimum time between two username changes. */
    public static final java.time.Duration USERNAME_CHANGE_COOLDOWN = java.time.Duration.ofDays(30);

    public static MeResponse of(UserEntity user) {
        Instant changedAt = user.getUsernameChangedAt();
        Instant next = changedAt == null ? null : changedAt.plus(USERNAME_CHANGE_COOLDOWN);
        if (next != null && !next.isAfter(Instant.now())) {
            next = null;
        }
        return new MeResponse(user.getId(), user.getEmail(), user.getEmailVerifiedAt() != null,
                user.getUsername(), user.getUsername() == null, next,
                AvatarUrls.of(user.getAccountNumber(), user.getAvatarUpdatedAt()), user.getAccountNumber(),
                AccountNumbers.qrPayload(user.getAccountNumber()), user.getBalanceMinor(),
                user.getPasswordHash() != null, user.getGoogleSub() != null, user.isPinSet());
    }

    @Override
    public String toString() {
        return "MeResponse[id=" + id + "]";
    }
}
