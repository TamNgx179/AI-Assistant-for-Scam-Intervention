package com.scamintervention.platform.features.auth.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import com.scamintervention.platform.common.security.Role;

/** An account (table app_user). Never returned from the API as is. */
@Entity
@Table(name = "app_user")
public class UserEntity {

    @Id
    private UUID id;

    @Column(name = "phone_e164", nullable = false, updatable = false, length = 16)
    private String phoneE164;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "display_name", nullable = false, length = 80)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected UserEntity() {
    }

    public UserEntity(UUID id, String phoneE164, String passwordHash, String displayName, Role role,
            long balanceMinor, Instant now) {
        this.id = id;
        this.phoneE164 = phoneE164;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.role = role;
        this.balanceMinor = balanceMinor;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void changePassword(String newHash, Instant now) {
        this.passwordHash = newHash;
        this.updatedAt = now;
    }

    public void changeRole(Role newRole, Instant now) {
        this.role = newRole;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getPhoneE164() {
        return phoneE164;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Role getRole() {
        return role;
    }

    public long getBalanceMinor() {
        return balanceMinor;
    }

    @Override
    public String toString() {
        return "UserEntity[id=" + id + ", role=" + role + "]";
    }
}
