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
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.auth.dto.ChangePasswordRequest;
import com.scamintervention.platform.features.auth.dto.LoginRequest;
import com.scamintervention.platform.features.auth.dto.PasswordResetRequest;
import com.scamintervention.platform.features.auth.dto.RegisterRequest;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Email + password authentication and the forgotten-password flow. Login answers the same way, in
 * about the same time, for an unknown email, a wrong password and a Google-only account, so it
 * never tells which emails have an account.
 */
@Service
@Profile("api")
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final PasswordResetService passwordReset;
    private final JwtService jwt;
    private final PasswordEncoder passwords;
    private final RedisRateLimiter rateLimiter;
    private final LoginLockout lockout;
    private final TransactionTemplate transaction;
    private final Reservations reservations;
    private final NotificationPublisher notifications;
    private final FeatureFlags features;
    private final AppProperties.Auth config;
    /** Hash checked when there is no password to compare, so every path spends one BCrypt comparison. */
    private final String dummyHash;

    AuthService(UserRepository users, RefreshTokenService refreshTokens, PasswordResetService passwordReset,
            JwtService jwt, PasswordEncoder passwords, RedisRateLimiter rateLimiter, LoginLockout lockout,
            TransactionTemplate transaction, Reservations reservations, NotificationPublisher notifications,
            FeatureFlags features, AppProperties properties) {
        this.features = features;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordReset = passwordReset;
        this.jwt = jwt;
        this.passwords = passwords;
        this.rateLimiter = rateLimiter;
        this.lockout = lockout;
        this.transaction = transaction;
        this.reservations = reservations;
        this.notifications = notifications;
        this.config = properties.auth();
        this.dummyHash = passwords.encode("timing-equaliser-" + UUID.randomUUID());
    }

    public TokenResponse register(RegisterRequest request, String clientIp) {
        features.require(Feature.REGISTRATION);
        limit("register-ip", clientIp, config.rateLimit().registerPerIp());
        // The DTO validators already accepted these values; normalising again cannot fail.
        String email = EmailAddresses.normalize(request.email()).orElseThrow();
        String username = Usernames.normalize(request.username()).orElseThrow();
        if (users.existsByEmail(email)) {
            throw emailTaken();
        }
        if (users.existsByUsername(username) || reservations.heldForOthers(username, null, Instant.now())) {
            throw usernameTaken();
        }
        String hash = passwords.encode(request.password());
        try {
            return transaction.execute(status -> {
                UserEntity user = users.saveAndFlush(UserEntity.withPassword(email, username, newAccountNumber(), hash,
                        Role.USER, config.initialBalanceMinor(), Instant.now()));
                return issueTokens(user);
            });
        } catch (DataIntegrityViolationException concurrentDuplicate) {
            // Two sign-ups raced past the checks; the unique indexes chose one. Report what clashed.
            throw users.existsByEmail(email) ? emailTaken() : usernameTaken();
        }
    }

    public TokenResponse login(LoginRequest request, String clientIp) {
        UserEntity account = authenticate(request, clientIp);
        return transaction.execute(status -> issueTokens(account));
    }

    /**
     * Review web sign-in: same checks as {@link #login}, but only a console account (REVIEWER or
     * ADMIN) gets a session. Any other account is refused before a refresh token exists, so a USER
     * never holds a web session.
     */
    public TokenResponse webLogin(LoginRequest request, String clientIp) {
        UserEntity account = authenticate(request, clientIp);
        if (!isConsoleRole(account.getRole())) {
            log.info("web_login_refused reason=not_reviewer");
            throw reviewerOnly();
        }
        return transaction.execute(status -> issueTokens(account));
    }

    /** Review web refresh: rotates like {@link #refresh}; a non-reviewer's family is ended and refused. */
    public TokenResponse webRefresh(String refreshToken) {
        TokenResponse next = refresh(refreshToken);
        if (!isConsoleRole(Role.valueOf(next.user().role()))) {
            refreshTokens.revokeFamily(next.refreshToken());
            throw reviewerOnly();
        }
        return next;
    }

    /** Review web logout: the cookie itself proves possession, so its family is ended whoever owns it. */
    public void webLogout(String refreshToken) {
        refreshTokens.revokeFamily(refreshToken);
    }

    static boolean isConsoleRole(Role role) {
        return role == Role.REVIEWER || role == Role.ADMIN;
    }

    static ApiException reviewerOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "REVIEWER_ONLY", "Only reviewer accounts can use the review console.");
    }

    /** Email + password check with lockout and rate limits; returns the account or throws. */
    private UserEntity authenticate(LoginRequest request, String clientIp) {
        Optional<String> email = EmailAddresses.normalize(request.email());
        String emailKey = email.orElse(request.email().strip().toLowerCase(java.util.Locale.ROOT));
        Optional<Duration> locked = lockout.lockedFor(emailKey);
        if (locked.isPresent()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_LOCKED",
                    "Too many failed logins for this email. Try again later.", locked.get());
        }
        limit("login-ip", clientIp, config.rateLimit().loginPerIp());
        limit("login-email", emailKey, config.rateLimit().loginPerEmail());

        Optional<UserEntity> user = email.flatMap(users::findByEmail);
        String storedHash = user.map(UserEntity::getPasswordHash).orElse(null);
        boolean comparable = request.password().getBytes(StandardCharsets.UTF_8).length <= PasswordPolicy.MAX_BYTES;
        boolean matches = comparable && storedHash != null && passwords.matches(request.password(), storedHash);
        if (!matches) {
            if (storedHash == null || !comparable) {
                passwords.matches("timing-equaliser", dummyHash);
            }
            lockout.recordFailure(emailKey);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect.");
        }
        lockout.clear(emailKey);
        return user.get();
    }

    /** Always succeeds (202): the code is created and mailed in the background when the email has an account. */
    public void requestPasswordOtp(String rawEmail, String clientIp) {
        limit("otp-ip", clientIp, config.rateLimit().otpPerIp());
        String email = EmailAddresses.normalize(rawEmail).orElseThrow();
        rateLimiter.hit("otp-email", email, config.rateLimit().otpPerEmail(), config.rateLimit().otpEmailWindow())
                .ifPresent(wait -> {
                    log.info("rate_limited bucket=otp-email");
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                            "Too many requests. Try again later.", wait);
                });
        passwordReset.requestCode(email);
    }

    /** 204 when the code is right; it stays usable for the reset that follows. Shares the reset rate limit. */
    public void verifyPasswordOtp(String rawEmail, String otp, String clientIp) {
        limit("reset-ip", clientIp, config.rateLimit().resetPerIp());
        passwordReset.verify(EmailAddresses.normalize(rawEmail).orElseThrow(), otp);
    }

    public void resetPassword(PasswordResetRequest request, String clientIp) {
        limit("reset-ip", clientIp, config.rateLimit().resetPerIp());
        passwordReset.reset(EmailAddresses.normalize(request.email()).orElseThrow(), request.otp(), request.newPassword());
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

    /**
     * Changes the password of an account that has one. Every session ends (other phones are signed
     * out) and this phone gets a new one. Attempts are limited per account, so a stolen unlocked
     * phone cannot be used to guess the current password.
     */
    public TokenResponse changePassword(UUID userId, ChangePasswordRequest request) {
        UserEntity user = ProfileService.load(users, userId);
        if (user.getPasswordHash() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "PASSWORD_NOT_SET",
                    "This account signs in with Google and has no password to change.");
        }
        sensitiveLimit("password-change-user", userId);
        boolean comparable = request.currentPassword().getBytes(StandardCharsets.UTF_8).length <= PasswordPolicy.MAX_BYTES;
        if (!comparable || !passwords.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INVALID", "The current password is incorrect.");
        }
        if (passwords.matches(request.newPassword(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED",
                    "Choose a new password that is different from the current one.");
        }
        String hash = passwords.encode(request.newPassword());
        return transaction.execute(status -> {
            UserEntity fresh = ProfileService.load(users, userId);
            fresh.changePassword(hash, Instant.now());
            users.saveAndFlush(fresh);
            int revoked = refreshTokens.revokeAllForUser(userId, "PASSWORD_CHANGED");
            log.info("password_changed user={} sessionsRevoked={}", userId, revoked);
            notifications.publish(userId, NotificationType.SECURITY_PASSWORD_CHANGED);
            return issueTokens(fresh);
        });
    }

    /** Limits checks of a secret (current password, deletion confirmation) per account. */
    void sensitiveLimit(String bucket, UUID userId) {
        rateLimiter.hit(bucket, userId.toString(), config.rateLimit().accountSecurityPerUser(),
                config.rateLimit().accountSecurityWindow()).ifPresent(wait -> {
                    log.info("rate_limited bucket={}", bucket);
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                            "Too many attempts. Try again later.", wait);
                });
    }

    /**
     * A fresh random account number not used by anyone yet and never used by a deleted account (the
     * unique index is the final guard against a live clash).
     */
    String newAccountNumber() {
        return AccountNumbers.generate(this::accountNumberUnavailable);
    }

    /** In use now, or retired because its account was deleted. */
    boolean accountNumberUnavailable(String accountNumber) {
        return users.existsByAccountNumber(accountNumber) || reservations.isRetired(accountNumber);
    }

    /** A new session (token family) for {@code user}; call inside a transaction. */
    TokenResponse issueTokens(UserEntity user) {
        return tokens(user, refreshTokens.issueNewFamily(user.getId()));
    }

    void limit(String bucket, String subject, int perWindow) {
        rateLimiter.hit(bucket, subject, perWindow, config.rateLimit().window()).ifPresent(wait -> {
            log.info("rate_limited bucket={}", bucket);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many requests. Try again later.", wait);
        });
    }

    private TokenResponse tokens(UserEntity user, RefreshTokenService.Issued refresh) {
        JwtService.IssuedAccessToken access = jwt.issue(user.getId(), user.getRole());
        return new TokenResponse("Bearer", access.value(), access.expiresInSeconds(), refresh.value(),
                refresh.expiresAt(), new TokenResponse.UserSummary(user.getId(),
                        user.getEmail(), user.getEmailVerifiedAt() != null, user.getUsername(), user.getAccountNumber(),
                        user.getRole().name()));
    }

    private static ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "This email is already registered.");
    }

    static ApiException usernameTaken() {
        return new ApiException(HttpStatus.CONFLICT, "USERNAME_TAKEN", "This username is already taken.");
    }

    private static ApiException invalidRefresh() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN",
                "The refresh token is invalid or expired. Log in again.");
    }
}
