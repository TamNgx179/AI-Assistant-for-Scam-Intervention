package com.scamintervention.platform.features.notification.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/** One app install's FCM registration token, owned by the account that registered it last. */
@Entity
@Table(name = "device_token")
public class DeviceTokenEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 4096, updatable = false)
    private String token;

    @Column(nullable = false, length = 10)
    private String platform;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Transient
    private boolean isNew;

    protected DeviceTokenEntity() {
    }

    public DeviceTokenEntity(UUID userId, String token, String platform, Instant now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.token = token;
        this.platform = platform;
        this.createdAt = now;
        this.lastSeenAt = now;
        this.isNew = true;
    }

    /** Seen again, possibly signed in to another account on the same install. */
    public void refresh(UUID owner, String newPlatform, Instant now) {
        this.userId = owner;
        this.platform = newPlatform;
        this.lastSeenAt = now;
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

    public String getToken() {
        return token;
    }

    public String getPlatform() {
        return platform;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    @Override
    public String toString() {
        return "DeviceTokenEntity[id=" + id + "]";
    }
}
