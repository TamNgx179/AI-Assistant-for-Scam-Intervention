package com.scamintervention.platform.features.payee.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/** A saved recipient: another user of the app, with an optional nickname. Not a "familiar" flag. */
@Entity
@Table(name = "payee")
public class PayeeEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "recipient_id", nullable = false, updatable = false)
    private UUID recipientId;

    @Column(length = 80)
    private String nickname;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew;

    protected PayeeEntity() {
    }

    public PayeeEntity(UUID ownerId, UUID recipientId, String nickname, Instant now) {
        this.id = UUID.randomUUID();
        this.ownerId = ownerId;
        this.recipientId = recipientId;
        this.nickname = nickname;
        this.createdAt = now;
        this.isNew = true;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public UUID getRecipientId() {
        return recipientId;
    }

    public String getNickname() {
        return nickname;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "PayeeEntity[id=" + id + "]";
    }
}
