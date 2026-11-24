package com.scamintervention.platform.features.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.dto.LoginRequest;
import com.scamintervention.platform.features.auth.dto.RegisterRequest;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Phone + password authentication. Login answers the same way, in about the same time, for an
 * unknown number and a wrong password, so it never tells which numbers have an account.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final JwtService jwt;
    private final PasswordEncoder passwords;
    private final RedisRateLimiter rateLimiter;
    private final LoginLockout lockout;
    private final TransactionTemplate transaction;
    private final AppProperties.Auth config;
    /** Hash checked when the number is unknown, so both paths spend one BCrypt comparison. */
    private final String dummyHash;

    AuthService(UserRepository users, RefreshTokenService refreshTokens, JwtService jwt, PasswordEncoder passwords,
            RedisRateLimiter rateLimiter, LoginLockout lockout, TransactionTemplate transaction,
            AppProperties properties) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.jwt = jwt;
        this.passwords = passwords;
        this.rateLimiter = rateLimiter;
        this.lockout = lockout;
        this.transaction = transaction;
        this.config = properties.auth();
        this.dummyHash = passwords.encode("timing-equaliser-" + UUID.randomUUID());
    }

    public TokenResponse register(RegisterRequest request, String clientIp) {
        limit("register-ip", clientIp, config.rateLimit().registerPerIp());
        // The DTO validators already accepted these values; normalising again cannot fail.
        String phone = PhoneNumbers.normalize(request.phone()).orElseThrow();
        String displayName = DisplayNames.normalize(request.displayName()).orElseThrow();
        if (users.existsByPhoneE164(phone)) {
            throw phoneTaken();
        }
        String hash = passwords.encode(request.password());
        try {
            return transaction.execute(status -> {
                UserEntity user = users.saveAndFlush(new UserEntity(UUID.randomUUID(), phone, hash, displayName,
                        Role.USER, config.initialBalanceMinor(), Instant.now()));
                return tokens(user, refreshTokens.issueNewFamily(user.getId()));
            });
        } catch (DataIntegrityViolationException concurrentDuplicate) {
            // Two sign-ups for the same number raced past the check; the unique index chose one.
            throw phoneTaken();
        }
    }

    public TokenResponse login(LoginRequest request, String clientIp) {
        String phoneKey = PhoneNumbers.normalize(request.phone()).orElse(request.phone().strip());
        Optional<Duration> locked = lockout.lockedFor(phoneKey);
        if (locked.isPresent()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_LOCKED",
                    "Too many failed logins for this number. Try again later.", locked.get());
        }
        limit("login-ip", clientIp, config.rateLimit().loginPerIp());
        limit("login-phone", phoneKey, config.rateLimit().loginPerPhone());

        Optional<UserEntity> user = PhoneNumbers.normalize(request.phone()).flatMap(users::findByPhoneE164);
        boolean comparable = request.password().getBytes(StandardCharsets.UTF_8).length <= PasswordPolicy.MAX_BYTES;
        boolean matches = comparable
                && user.isPresent()
                && passwords.matches(request.password(), user.get().getPasswordHash());
        if (!matches) {
            if (user.isEmpty() || !comparable) {
                passwords.matches("timing-equaliser", dummyHash);
            }
            lockout.recordFailure(phoneKey);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Phone number or password is incorrect.");
        }
        lockout.clear(phoneKey);
        UserEntity account = user.get();
        return transaction.execute(status -> tokens(account, refreshTokens.issueNewFamily(account.getId())));
    }

    public TokenResponse refresh(String refreshToken) {
        Optional<UUID> owner = refreshTokens.ownerOf(refreshToken);
        if (owner.isEmpty()) {
            throw invalidRefresh();
        }
        limit("refresh-user", owner.get().toString(), config.rateLimit().refreshPerUser());
        return switch (refreshTokens.rotate(refreshToken)) {
            case RefreshTokenService.Rotation.Rotated rotated -> users.findById(rotated.userId())
                    .map(user -> tokens(user, rotated.token()))
                    .orElseThrow(AuthService::invalidRefresh);
            case RefreshTokenService.Rotation.Reused reused -> throw new ApiException(HttpStatus.UNAUTHORIZED,
                    "REFRESH_TOKEN_REUSED", "This session was ended because a refresh token was used twice. Log in again.");
            case RefreshTokenService.Rotation.Invalid invalid -> throw invalidRefresh();
        };
    }

    public void logout(String refreshToken, UUID userId) {
        refreshTokens.revokeFamilyOf(refreshToken, userId);
    }

    private TokenResponse tokens(UserEntity user, RefreshTokenService.Issued refresh) {
        JwtService.IssuedAccessToken access = jwt.issue(user.getId(), user.getRole());
        return new TokenResponse("Bearer", access.value(), access.expiresInSeconds(), refresh.value(),
                refresh.expiresAt(), new TokenResponse.UserSummary(user.getId(), user.getDisplayName(),
                        PhoneNumbers.mask(user.getPhoneE164()), user.getRole().name()));
    }

    private void limit(String bucket, String subject, int perWindow) {
        rateLimiter.hit(bucket, subject, perWindow, config.rateLimit().window()).ifPresent(wait -> {
            log.info("rate_limited bucket={}", bucket);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many requests. Try again later.", wait);
        });
    }

    private static ApiException phoneTaken() {
        return new ApiException(HttpStatus.CONFLICT, "PHONE_TAKEN", "This phone number is already registered.");
    }

    private static ApiException invalidRefresh() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN",
                "The refresh token is invalid or expired. Log in again.");
    }
}
