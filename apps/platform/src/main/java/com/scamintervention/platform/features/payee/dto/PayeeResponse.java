package com.scamintervention.platform.features.payee.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * A saved recipient with the recipient's current username and avatar. There is no
 * "familiar" flag: saving someone does not make them familiar.
 */
public record PayeeResponse(UUID id, String accountNumber, String username, String avatarUrl, String nickname,
        Instant createdAt) {

    @Override
    public String toString() {
        return "PayeeResponse[id=" + id + "]";
    }
}
