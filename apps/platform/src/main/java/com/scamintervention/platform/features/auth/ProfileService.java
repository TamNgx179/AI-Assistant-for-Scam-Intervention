package com.scamintervention.platform.features.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.auth.dto.LookupResponse;
import com.scamintervention.platform.features.auth.dto.MeResponse;
import com.scamintervention.platform.features.auth.dto.SearchResult;
import com.scamintervention.platform.features.auth.dto.UsernameAvailability;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The caller's own profile (read, choose or change the username) and finding recipients. Nothing
 * here can change role, balance, email or account number.
 *
 * <p>A username may be changed once per 30 days; the old name is then held for 30 days so nobody
 * else can take a name people still associate with its previous owner.
 */
@Service
@Profile("api")
class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    private final UserRepository users;
    private final AccountDirectory directory;
    private final Reservations reservations;
    private final RedisRateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final FeatureFlags features;
    private final AppProperties.RateLimit limits;

    ProfileService(UserRepository users, AccountDirectory directory, Reservations reservations,
            RedisRateLimiter rateLimiter, TransactionTemplate transaction, FeatureFlags features,
            AppProperties properties) {
        this.features = features;
        this.users = users;
        this.directory = directory;
        this.reservations = reservations;
        this.rateLimiter = rateLimiter;
        this.transaction = transaction;
        this.limits = properties.auth().rateLimit();
    }

    MeResponse me(UUID userId) {
        return MeResponse.of(load(users, userId));
    }

    /** Public check used while typing a username; the claim itself re-checks everything. */
    UsernameAvailability availability(String raw, String clientIp) {
        limit("username-check-ip", clientIp, limits.usernameCheckPerIp());
        String typed = raw == null ? "" : raw.strip().toLowerCase(java.util.Locale.ROOT);
        var username = Usernames.normalize(typed);
        if (username.isEmpty()) {
            boolean reserved = Usernames.RESERVED.contains(typed);
            return new UsernameAvailability(typed, false, reserved ? "RESERVED" : "INVALID");
        }
        String name = username.get();
        boolean taken = users.existsByUsername(name) || reservations.heldForOthers(name, null, Instant.now());
        return new UsernameAvailability(name, !taken, taken ? "TAKEN" : null);
    }

    /** True when nobody else owns or holds {@code username}; {@code userId} may reclaim its own hold. */
    boolean claimable(String username, UUID userId) {
        return !users.existsByUsername(username) && !reservations.heldForOthers(username, userId, Instant.now());
    }

    MeResponse setUsername(UUID userId, String rawUsername) {
        String username = Usernames.normalize(rawUsername).orElseThrow();
        try {
            return transaction.execute(status -> {
                UserEntity user = load(users, userId);
                Instant now = Instant.now();
                String previous = user.getUsername();
                if (username.equals(previous)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "USERNAME_UNCHANGED", "This is already your username.");
                }
                if (previous != null) {
                    // Choosing a first username always works; changing an existing one can be switched off.
                    features.require(Feature.USERNAME_CHANGE);
                    Instant changedAt = user.getUsernameChangedAt();
                    if (changedAt != null && changedAt.plus(MeResponse.USERNAME_CHANGE_COOLDOWN).isAfter(now)) {
                        throw new ApiException(HttpStatus.CONFLICT, "USERNAME_CHANGE_TOO_SOON",
                                "A username can be changed once every 30 days. Next change: "
                                        + changedAt.plus(MeResponse.USERNAME_CHANGE_COOLDOWN) + ".");
                    }
                }
                if (!claimable(username, userId)) {
                    throw AuthService.usernameTaken();
                }
                reservations.releaseUsername(username); // own expired or reclaimed hold
                if (previous == null) {
                    user.assignUsername(username, now);
                } else {
                    reservations.holdUsername(previous, userId, now);
                    user.changeUsername(username, now);
                    log.info("username_changed user={}", userId);
                }
                return MeResponse.of(users.saveAndFlush(user));
            });
        } catch (DataIntegrityViolationException concurrentClaim) {
            // Two users claimed the same name at once; the unique index chose one.
            throw AuthService.usernameTaken();
        }
    }

    List<SearchResult> search(UUID callerId, String query) {
        load(users, callerId); // a deleted account's leftover access token gets 401
        features.require(Feature.RECIPIENT_SEARCH);
        limit("search-user", callerId.toString(), limits.searchPerUser());
        return directory.search(query, callerId).stream().map(SearchResult::of).toList();
    }

    LookupResponse lookup(UUID callerId, String query) {
        load(users, callerId);
        limit("lookup-user", callerId.toString(), limits.lookupPerUser());
        return switch (directory.find(query)) {
            case AccountDirectory.Lookup.Found found -> LookupResponse.of(found.account(), callerId);
            case AccountDirectory.Lookup.NotFound notFound -> throw accountNotFound();
            case AccountDirectory.Lookup.Invalid invalid -> throw lookupInvalid();
        };
    }

    private void limit(String bucket, String subject, int perWindow) {
        rateLimiter.hit(bucket, subject, perWindow, limits.window()).ifPresent(wait -> {
            log.info("rate_limited bucket={}", bucket);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
    }

    static ApiException accountNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "No account matches this username or account number.");
    }

    static ApiException lookupInvalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "LOOKUP_QUERY_INVALID",
                "Enter a username, a 10-digit account number or scan a Secure Shark QR code.");
    }

    static UserEntity load(UserRepository users, UUID userId) {
        // The token was issued for an account that exists; a missing row means it was deleted.
        return users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                "This account no longer exists. Log in again."));
    }
}
