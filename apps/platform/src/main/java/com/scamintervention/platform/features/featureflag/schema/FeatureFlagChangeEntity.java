package com.scamintervention.platform.features.featureflag.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/** One switch of a flag: who, when, to what, and why. Never updated. */
@Entity
@Table(name = "feature_flag_change")
public class FeatureFlagChangeEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "flag_key", nullable = false, updatable = false, length = 40)
    private String key;

    @Column(nullable = false, updatable = false)
    private boolean enabled;

    @Column(nullable = false, updatable = false, length = 200)
    private String reason;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "actor_email", nullable = false, updatable = false, length = 254)
    private String actorEmail;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    @Transient
    private boolean isNew;

    protected FeatureFlagChangeEntity() {
    }

    public FeatureFlagChangeEntity(String key, boolean enabled, String reason, UUID actorId, String actorEmail,
            Instant now) {
        this.id = UUID.randomUUID();
        this.key = key;
        this.enabled = enabled;
        this.reason = reason;
        this.actorId = actorId;
        this.actorEmail = actorEmail;
        this.changedAt = now;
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

    public String getKey() {
        return key;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getReason() {
        return reason;
    }

    public String getActorEmail() {
        return actorEmail;
    }

    public Instant getChangedAt() {
        return changedAt;
    }
}
