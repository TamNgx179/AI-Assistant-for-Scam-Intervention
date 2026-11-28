package com.scamintervention.platform.features.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.schema.RefreshTokenEntity;
import com.scamintervention.platform.features.auth.schema.RefreshTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refresh tokens: 256 random bits, only their SHA-256 stored, valid {@code refreshTokenTtl} from
 * issue. Every refresh rotates the token within its family (sliding expiry); presenting a token
 * that was already rotated or revoked is treated as theft and revokes the whole family.
 */
@Service
class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Revocations made on purpose by the account owner: replaying such a token is not theft. */
    private static final Set<String> ENDED_BY_OWNER = Set.of("LOGOUT", "PASSWORD_RESET", "GOOGLE_TAKEOVER");

    private final RefreshTokenRepository tokens;
    private final Duration ttl;

    RefreshTokenService(RefreshTokenRepository tokens, AppProperties properties) {
        this.tokens = tokens;
        this.ttl = properties.auth().refreshTokenTtl();
    }

    record Issued(String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "Issued[expiresAt=" + expiresAt + "]";
        }
    }

    sealed interface Rotation {
        record Rotated(UUID userId, Issued token) implements Rotation {
        }

        record Invalid() implements Rotation {
        }

        record Reused(UUID userId) implements Rotation {
        }
    }

    /** First token of a new login (new family). Runs inside the caller's transaction. */
    @Transactional
    Issued issueNewFamily(UUID userId) {
        return issue(userId, UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    }

    /** Owner of a currently stored token (any state), used to rate-limit refresh per user. */
    @Transactional(readOnly = true)
    Optional<UUID> ownerOf(String raw) {
        return wellFormed(raw) ? tokens.findByTokenHash(sha256(raw)).map(RefreshTokenEntity::getUserId) : Optional.empty();
    }

    /**
     * Rotates {@code raw}. Returns a result instead of throwing so that a family revoked because
     * of reuse is committed even though the request fails.
     */
    @Transactional
    Rotation rotate(String raw) {
        if (!wellFormed(raw)) {
            return new Rotation.Invalid();
        }
        Optional<RefreshTokenEntity> found = tokens.findByTokenHash(sha256(raw));
        if (found.isEmpty()) {
            return new Rotation.Invalid();
        }
        RefreshTokenEntity current = found.get();
        Instant now = Instant.now();
        if (current.getRotatedAt() == null && current.getRevokeReason() != null
                && ENDED_BY_OWNER.contains(current.getRevokeReason())) {
            // Ended on purpose by its owner, not replayed by a thief: just invalid.
            return new Rotation.Invalid();
        }
        if (current.getRotatedAt() != null || current.getRevokedAt() != null) {
            return reused(current, now);
        }
        if (!current.getExpiresAt().isAfter(now)) {
            return new Rotation.Invalid();
        }
        UUID replacementId = UUID.randomUUID();
        if (tokens.markRotated(current.getId(), replacementId, now) == 0) {
            // Another request rotated it between our read and this update: the same token was used twice.
            return reused(current, now);
        }
        Issued next = issue(current.getUserId(), current.getFamilyId(), replacementId, now);
        return new Rotation.Rotated(current.getUserId(), next);
    }

    /** Logout: revokes the family of {@code raw} if it belongs to {@code userId}; silent otherwise. */
    @Transactional
    void revokeFamilyOf(String raw, UUID userId) {
        if (!wellFormed(raw)) {
            return;
        }
        tokens.findByTokenHash(sha256(raw))
                .filter(token -> token.getUserId().equals(userId))
                .ifPresent(token -> tokens.revokeFamily(token.getFamilyId(), "LOGOUT", Instant.now()));
    }

    /** Web logout / refusal: revokes the family of {@code raw} whoever owns it (the cookie proves possession). */
    @Transactional
    void revokeFamily(String raw) {
        if (!wellFormed(raw)) {
            return;
        }
        tokens.findByTokenHash(sha256(raw)).ifPresent(token -> tokens.revokeFamily(token.getFamilyId(), "LOGOUT", Instant.now()));
    }

    /** Ends every session of a user; {@code reason} must be one of ENDED_BY_OWNER. Joins the caller's transaction. */
    @Transactional
    int revokeAllForUser(UUID userId, String reason) {
        return tokens.revokeAllForUser(userId, reason, Instant.now());
    }

    private Rotation reused(RefreshTokenEntity token, Instant now) {
        int revoked = tokens.revokeFamily(token.getFamilyId(), "REUSE_DETECTED", now);
        log.warn("REFRESH_TOKEN_REUSED family={} revoked={}", token.getFamilyId(), revoked);
        return new Rotation.Reused(token.getUserId());
    }

    private Issued issue(UUID userId, UUID familyId, UUID id, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = now.plus(ttl);
        tokens.save(new RefreshTokenEntity(id, userId, familyId, sha256(value), expiresAt, now));
        return new Issued(value, expiresAt);
    }

    private static boolean wellFormed(String raw) {
        return raw != null && FORMAT.matcher(raw).matches();
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
