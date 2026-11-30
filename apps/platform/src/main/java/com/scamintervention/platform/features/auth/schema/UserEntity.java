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

    /** Normalised (trimmed, lower case) address; unique. */
    @Column(nullable = false, updatable = false, length = 254)
    private String email;

    /** When the owner proved this address (reset OTP, Google, seed); null until then. */
    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    /** BCrypt hash; null for an account that only signs in with Google. */
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** PIN credentials are written exclusively by PinService's serialized SQL transactions. */
    @Column(name = "pin_hash", length = 100, insertable = false, updatable = false)
    private String pinHash;

    public boolean isPinSet() {
        return pinHash != null;
    }

    @Column(name = "google_sub", length = 255)
    private String googleSub;

    /** Lower case; null until a Google-created account chooses one. May change once per 30 days. */
    @Column(length = 30)
    private String username;

    /** 10 random digits assigned by the server; never changes. */
    @Column(name = "account_number", nullable = false, updatable = false, length = 10)
    private String accountNumber;

    /** Last username change (the first choice is not a change); null if never changed. */
    @Column(name = "username_changed_at")
    private Instant usernameChangedAt;

    /** Set while the user has an avatar; doubles as its cache version. */
    @Column(name = "avatar_updated_at")
    private Instant avatarUpdatedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    /**
     * Written by JPA only on insert. After that only {@code Wallets} changes it, with conditional SQL
     * updates, so saving an entity loaded before a transfer can never write back a stale balance.
     */
    @Column(name = "balance_minor", nullable = false, updatable = false)
    private long balanceMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected UserEntity() {
    }

    /** An account created with a password (email not yet proven). */
    public static UserEntity withPassword(String email, String username, String accountNumber, String passwordHash,
            Role role, long balanceMinor, Instant now) {
        UserEntity user = new UserEntity(email, accountNumber, role, balanceMinor, now);
        user.username = username;
        user.passwordHash = passwordHash;
        return user;
    }

    /** An account created by Google sign-in: no password, email proven by Google. */
    public static UserEntity withGoogle(String email, String googleSub, String accountNumber, long balanceMinor,
            Instant now) {
        UserEntity user = new UserEntity(email, accountNumber, Role.USER, balanceMinor, now);
        user.googleSub = googleSub;
        user.emailVerifiedAt = now;
        return user;
    }

    private UserEntity(String email, String accountNumber, Role role, long balanceMinor, Instant now) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.accountNumber = accountNumber;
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

    /** Replaces an existing username; the caller enforces the 30-day rule and holds the old name. */
    public void changeUsername(String newUsername, Instant now) {
        this.username = newUsername;
        this.usernameChangedAt = now;
        this.updatedAt = now;
    }

    public void avatarChanged(Instant at) {
        this.avatarUpdatedAt = at;
        this.updatedAt = at == null ? Instant.now() : at;
    }

    /** Sets the username if none is set yet; returns false (and changes nothing) otherwise. */
    public boolean assignUsername(String newUsername, Instant now) {
        if (username != null) {
            return false;
        }
        this.username = newUsername;
        this.updatedAt = now;
        return true;
    }

    public void markEmailVerified(Instant now) {
        if (emailVerifiedAt == null) {
            this.emailVerifiedAt = now;
            this.updatedAt = now;
        }
    }

    /**
     * Links a Google account. When the email was never proven, the existing password may have been
     * set by someone else, so it is removed: Google has just proven who owns the address.
     *
     * @return true when an unproven password was removed (caller must also end every session)
     */
    public boolean linkGoogle(String sub, Instant now) {
        boolean takeOver = emailVerifiedAt == null && passwordHash != null;
        if (takeOver) {
            this.passwordHash = null;
        }
        this.googleSub = sub;
        this.emailVerifiedAt = emailVerifiedAt == null ? now : emailVerifiedAt;
        this.updatedAt = now;
        return takeOver;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getGoogleSub() {
        return googleSub;
    }

    public String getUsername() {
        return username;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public Instant getUsernameChangedAt() {
        return usernameChangedAt;
    }

    public Instant getAvatarUpdatedAt() {
        return avatarUpdatedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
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
