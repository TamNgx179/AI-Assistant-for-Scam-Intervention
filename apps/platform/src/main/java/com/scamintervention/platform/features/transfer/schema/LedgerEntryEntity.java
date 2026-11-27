package com.scamintervention.platform.features.transfer.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One side of a released transfer. Never updated; unique per (transfer, direction). */
@Entity
@Table(name = "ledger_entry")
public class LedgerEntryEntity {

    public static final String DEBIT = "DEBIT";
    public static final String CREDIT = "CREDIT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transfer_id", nullable = false, updatable = false)
    private UUID transferId;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false, length = 6)
    private String direction;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @Column(name = "balance_after", nullable = false, updatable = false)
    private long balanceAfter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntryEntity() {
    }

    public LedgerEntryEntity(UUID transferId, UUID userId, String direction, long amountMinor, long balanceAfter,
            Instant now) {
        this.transferId = transferId;
        this.userId = userId;
        this.direction = direction;
        this.amountMinor = amountMinor;
        this.balanceAfter = balanceAfter;
        this.createdAt = now;
    }
}
