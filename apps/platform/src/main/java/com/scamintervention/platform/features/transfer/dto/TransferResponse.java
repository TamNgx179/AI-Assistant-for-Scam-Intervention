package com.scamintervention.platform.features.transfer.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A transfer as one of its two parties sees it. {@code direction} is OUT for the sender and IN for
 * the recipient; {@code counterparty} is the other party. Only the sender gets {@code lane} and
 * {@code hold}; {@code balanceMinor} is the sender's new balance and only comes with a create.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransferResponse(
        UUID id,
        String direction,
        String status,
        String lane,
        long amountMinor,
        String note,
        Party counterparty,
        Hold hold,
        Instant createdAt,
        Instant releasedAt,
        long version,
        Long balanceMinor,
        InterventionResponse intervention) {

    /** The other party; {@code username} / {@code avatarUrl} are null when unknown or the account was deleted. */
    public record Party(String accountNumber, String username, String avatarUrl) {
    }

    /** Why and how a held transfer waits for verification (P14 runs the questions). */
    public record Hold(String reason, String mode, String firstQuestion, Instant expiresAt) {
    }

    public TransferResponse withBalance(long balance) {
        return new TransferResponse(id, direction, status, lane, amountMinor, note, counterparty, hold, createdAt,
                releasedAt, version, balance, intervention);
    }
}
