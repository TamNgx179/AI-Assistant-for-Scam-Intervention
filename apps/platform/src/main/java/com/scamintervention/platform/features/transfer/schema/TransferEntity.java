package com.scamintervention.platform.features.transfer.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import com.scamintervention.platform.features.transfer.TransferTypes.HoldMode;
import com.scamintervention.platform.features.transfer.TransferTypes.HoldReason;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * The source of truth for a transfer's state. Only {@code TransferStateMachine} (through
 * {@link #decide}) changes the status; {@code version} rejects a change made from a stale copy.
 */
@Entity
@Table(name = "transfer")
public class TransferEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(name = "recipient_id", updatable = false)
    private UUID recipientId;

    @Column(name = "recipient_account_number", nullable = false, updatable = false, length = 10)
    private String recipientAccountNumber;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @Column(length = 140, updatable = false)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8, updatable = false)
    private Lane lane;

    @Column(name = "risk_level", length = 8)
    private String riskLevel;

    @Enumerated(EnumType.STRING)
    @Column(name = "hold_reason", length = 24)
    private HoldReason holdReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "hold_mode", length = 16)
    private HoldMode holdMode;

    @Column(name = "first_question", length = 500)
    private String firstQuestion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    private String signals;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Transient
    private boolean isNew;

    protected TransferEntity() {
    }

    public TransferEntity(UUID userId, UUID recipientId, String recipientAccountNumber, long amountMinor, String note,
            Lane lane, String signals, UUID idempotencyKey, String requestHash, Instant now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.recipientId = recipientId;
        this.recipientAccountNumber = recipientAccountNumber;
        this.amountMinor = amountMinor;
        this.note = note;
        this.lane = lane;
        this.signals = signals;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.createdAt = now;
        this.status = Status.ASSESSING;
        this.isNew = true;
    }

    /** Applies a decision already validated by the state machine. */
    public void decide(Status next, String riskLevel, HoldReason reason, HoldMode mode, String firstQuestion,
            Instant expiresAt, Instant now) {
        this.status = next;
        this.riskLevel = riskLevel;
        this.holdReason = reason;
        this.holdMode = mode;
        this.firstQuestion = firstQuestion;
        this.expiresAt = expiresAt;
        this.decidedAt = now;
        if (next == Status.RELEASED) {
            this.releasedAt = now;
        }
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getRecipientId() {
        return recipientId;
    }

    public String getRecipientAccountNumber() {
        return recipientAccountNumber;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getNote() {
        return note;
    }

    public Status getStatus() {
        return status;
    }

    public Lane getLane() {
        return lane;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public HoldReason getHoldReason() {
        return holdReason;
    }

    public HoldMode getHoldMode() {
        return holdMode;
    }

    public String getFirstQuestion() {
        return firstQuestion;
    }

    public UUID getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    /** Finalizes a held transfer while preserving the original hold time and audit fields. */
    public void finish(Status next, Instant now) {
        this.status = next;
        if (next == Status.RELEASED) this.releasedAt = now;
    }

    public Instant getReleasedAt() {
        return releasedAt;
    }
}
