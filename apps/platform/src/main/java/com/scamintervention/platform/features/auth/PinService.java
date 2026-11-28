package com.scamintervention.platform.features.auth;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.VerificationProperties;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Auth owns all PIN state. Account row locks serialize verification, change and reset. */
@Service
@Profile("api")
class PinService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final PasswordResetService codes;
    private final NotificationPublisher notifications;
    private final TransactionTemplate transaction;
    private final VerificationProperties.Pin policy;

    PinService(JdbcTemplate jdbc, PasswordEncoder encoder, PasswordResetService codes,
            NotificationPublisher notifications, TransactionTemplate transaction, VerificationProperties properties) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.codes = codes;
        this.notifications = notifications;
        this.transaction = new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.policy = properties.pin();
    }

    private record Account(UUID id, String email, String passwordHash, String pinHash, int failures, Instant lockedUntil) {
        @Override public String toString() { return "PinAccount[id=" + id + "]"; }
    }

    private Account lock(UUID id) {
        return jdbc.query("select id, email, password_hash, pin_hash, pin_failures, pin_locked_until "
                + "from app_user where id = ? for update", (rs, row) -> {
                    Timestamp locked = rs.getTimestamp("pin_locked_until");
                    return new Account(id, rs.getString("email"), rs.getString("password_hash"),
                            rs.getString("pin_hash"), rs.getInt("pin_failures"), locked == null ? null : locked.toInstant());
                }, id).stream().findFirst().orElseThrow(() -> error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED"));
    }

    void create(UUID id, String pin) {
        PinPolicy.validate(pin);
        String hash = encoder.encode(pin);
        reject(transaction.execute(status -> {
            Account account = lock(id);
            if (account.pinHash() != null) return error(HttpStatus.CONFLICT, "PIN_ALREADY_SET");
            replace(id, hash);
            return null;
        }));
    }

    void verify(UUID id, String pin) {
        reject(transaction.execute(status -> check(lock(id), pin)));
    }

    void change(UUID id, String currentPin, String newPin) {
        PinPolicy.validate(newPin);
        String hash = encoder.encode(newPin);
        reject(transaction.execute(status -> {
            Account account = lock(id);
            ApiException refused = check(account, currentPin);
            if (refused != null) return refused;
            if (encoder.matches(newPin, account.pinHash())) return error(HttpStatus.BAD_REQUEST, "PIN_UNCHANGED");
            replace(id, hash);
            notifications.publish(id, NotificationType.SECURITY_PIN_CHANGED);
            return null;
        }));
    }

    void reset(UUID id, String newPin, String password, String otp) {
        PinPolicy.validate(newPin);
        String hash = encoder.encode(newPin);
        reject(transaction.execute(status -> {
            Account account = lock(id);
            if (account.passwordHash() != null) {
                if (password == null || PasswordPolicy.utf8Bytes(password) > PasswordPolicy.MAX_BYTES
                        || !encoder.matches(password, account.passwordHash())) {
                    return error(HttpStatus.FORBIDDEN, "PASSWORD_INVALID");
                }
            } else if (!codes.consumePinCode(account.email(), otp)) {
                return error(HttpStatus.BAD_REQUEST, "OTP_INVALID");
            }
            replace(id, hash);
            notifications.publish(id, NotificationType.SECURITY_PIN_CHANGED);
            return null;
        }));
    }

    void requestResetCode(UUID id) {
        String email = transaction.execute(status -> {
            Account account = lock(id);
            if (account.passwordHash() != null) throw error(HttpStatus.CONFLICT, "PIN_RESET_USE_PASSWORD");
            return account.email();
        });
        codes.requestPinCode(email);
    }

    /** Return the refusal so the transaction commits the counter before the caller throws it. */
    private ApiException check(Account account, String pin) {
        if (account.pinHash() == null) return error(HttpStatus.CONFLICT, "PIN_NOT_SET");
        Instant now = Instant.now();
        if (account.lockedUntil() != null && account.lockedUntil().isAfter(now)) {
            return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "PIN_LOCKED", "Try again later.",
                    Duration.between(now, account.lockedUntil()));
        }
        if (pin != null && pin.matches("[0-9]{6}") && encoder.matches(pin, account.pinHash())) {
            jdbc.update("update app_user set pin_failures = 0, pin_locked_until = null where id = ?", account.id());
            return null;
        }
        int failures = account.failures() + 1;
        boolean locked = failures >= policy.maxFailures();
        jdbc.update("update app_user set pin_failures = ?, pin_locked_until = ? where id = ?",
                locked ? 0 : failures, locked ? Timestamp.from(now.plus(policy.lockDuration())) : null, account.id());
        return error(HttpStatus.FORBIDDEN, "PIN_INVALID").withProperty("remainingAttempts",
                locked ? 0 : policy.maxFailures() - failures);
    }

    private void replace(UUID id, String hash) {
        jdbc.update("update app_user set pin_hash = ?, pin_set_at = ?, pin_failures = 0, "
                + "pin_locked_until = null, version = version + 1 where id = ?", hash, Timestamp.from(Instant.now()), id);
    }

    private static ApiException error(HttpStatus status, String code) {
        return new ApiException(status, code, "The PIN security request could not be completed.");
    }

    private static void reject(ApiException error) {
        if (error != null) throw error;
    }
}
