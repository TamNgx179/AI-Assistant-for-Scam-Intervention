package com.scamintervention.platform.features.auth;

import java.time.Instant;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.dto.LookupResponse;
import com.scamintervention.platform.features.auth.dto.MeResponse;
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
 * The caller's own profile (read, rename, choose a username once) and recipient lookup. Nothing
 * here can change role, balance, email or account number.
 */
@Service
@Profile("api")
class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    private final UserRepository users;
    private final AccountDirectory directory;
    private final RedisRateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final AppProperties.RateLimit limits;

    ProfileService(UserRepository users, AccountDirectory directory, RedisRateLimiter rateLimiter,
            TransactionTemplate transaction, AppProperties properties) {
        this.users = users;
        this.directory = directory;
        this.rateLimiter = rateLimiter;
        this.transaction = transaction;
        this.limits = properties.auth().rateLimit();
    }

    MeResponse me(UUID userId) {
        return MeResponse.of(load(userId));
    }

    MeResponse rename(UUID userId, String rawDisplayName) {
        String displayName = DisplayNames.normalize(rawDisplayName).orElseThrow();
        return transaction.execute(status -> {
            UserEntity user = load(userId);
            user.rename(displayName, Instant.now());
            return MeResponse.of(users.saveAndFlush(user));
        });
    }

    MeResponse chooseUsername(UUID userId, String rawUsername) {
        String username = Usernames.normalize(rawUsername).orElseThrow();
        try {
            return transaction.execute(status -> {
                UserEntity user = load(userId);
                if (user.getUsername() != null) {
                    throw new ApiException(HttpStatus.CONFLICT, "USERNAME_ALREADY_SET",
                            "A username is already set and cannot be changed.");
                }
                if (users.existsByUsername(username)) {
                    throw AuthService.usernameTaken();
                }
                user.assignUsername(username, Instant.now());
                return MeResponse.of(users.saveAndFlush(user));
            });
        } catch (DataIntegrityViolationException concurrentClaim) {
            // Two users claimed the same name at once; the unique index chose one.
            throw AuthService.usernameTaken();
        }
    }

    LookupResponse lookup(UUID callerId, String query) {
        rateLimiter.hit("lookup-user", callerId.toString(), limits.lookupPerUser(), limits.window()).ifPresent(wait -> {
            log.info("rate_limited bucket=lookup-user");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        return switch (directory.find(query)) {
            case AccountDirectory.Lookup.Found found -> LookupResponse.of(found.account(), callerId);
            case AccountDirectory.Lookup.NotFound notFound -> throw accountNotFound();
            case AccountDirectory.Lookup.Invalid invalid -> throw lookupInvalid();
        };
    }

    static ApiException accountNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "No account matches this username or account number.");
    }

    static ApiException lookupInvalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "LOOKUP_QUERY_INVALID",
                "Enter a username, a 10-digit account number or scan a Fraud Detection QR code.");
    }

    private UserEntity load(UUID userId) {
        // The token was issued for an account that exists; a missing row means it was removed.
        return users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                "This account no longer exists. Log in again."));
    }
}
