package com.scamintervention.platform.features.auth;

import java.time.Instant;

/**
 * Where clients load an avatar from. The {@code v} parameter changes with every upload, so a cached
 * copy is never shown after the picture changed.
 */
public final class AvatarUrls {

    private AvatarUrls() {
    }

    /** Null when the account has no avatar. */
    public static String of(String accountNumber, Instant updatedAt) {
        return updatedAt == null ? null : "/v1/accounts/" + accountNumber + "/avatar?v=" + updatedAt.toEpochMilli();
    }
}
