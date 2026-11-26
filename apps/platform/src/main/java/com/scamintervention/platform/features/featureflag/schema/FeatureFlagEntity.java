package com.scamintervention.platform.features.featureflag.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** The stored state of one feature flag. {@code version} stops two admins overwriting each other. */
@Entity
@Table(name = "feature_flag")
public class FeatureFlagEntity {

    @Id
    @Column(name = "flag_key", length = 40)
    private String key;

    @Column(nullable = false)
    private boolean enabled;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected FeatureFlagEntity() {
    }

    public FeatureFlagEntity(String key, boolean enabled, Instant now) {
        this.key = key;
        this.enabled = enabled;
        this.updatedAt = now;
    }

    public void change(boolean enabled, UUID actorId, Instant now) {
        this.enabled = enabled;
        this.updatedBy = actorId;
        this.updatedAt = now;
    }

    public String getKey() {
        return key;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }
}
