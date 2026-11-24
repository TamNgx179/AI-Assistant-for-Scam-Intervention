package com.scamintervention.platform.features.auth.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/** A one-time Google sign-in nonce (only its SHA-256 is stored). */
@Entity
@Table(name = "oauth_challenge")
public class OAuthChallengeEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "nonce_hash", nullable = false, updatable = false, length = 64)
    private String nonceHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew;

    protected OAuthChallengeEntity() {
    }

    public OAuthChallengeEntity(String nonceHash, Instant expiresAt, Instant now) {
        this.id = UUID.randomUUID();
        this.nonceHash = nonceHash;
        this.expiresAt = expiresAt;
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

    public String getNonceHash() {
        return nonceHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }
}
