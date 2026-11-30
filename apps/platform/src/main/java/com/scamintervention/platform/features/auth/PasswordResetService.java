package com.scamintervention.platform.features.auth;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.PreDestroy;

import com.scamintervention.platform.common.mail.MailSender;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.schema.EmailOtpEntity;
import com.scamintervention.platform.features.auth.schema.EmailOtpRepository;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Forgotten password: a 6-digit code by email, then a new password. Asking for a code always
 * answers the same way and does the lookup in the background, so neither the body nor the timing
 * shows which emails have an account. Only an HMAC of each code is stored.
 */
@Service
@Profile("api")
class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final EmailOtpRepository otps;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder passwords;
    private final LoginLockout lockout;
    private final MailSender mail;
    private final NotificationPublisher notifications;
    private final TransactionTemplate transaction;
    private final AppProperties.Otp config;
    private final byte[] hmacKey;
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    PasswordResetService(UserRepository users, EmailOtpRepository otps, RefreshTokenService refreshTokens,
            PasswordEncoder passwords, LoginLockout lockout, MailSender mail, NotificationPublisher notifications,
            TransactionTemplate transaction, AppProperties properties) {
        this.users = users;
        this.otps = otps;
        this.refreshTokens = refreshTokens;
        this.passwords = passwords;
        this.lockout = lockout;
        this.mail = mail;
        this.notifications = notifications;
        this.transaction = transaction;
        this.config = properties.auth().otp();
        // A key of its own, derived from JWT_SECRET, so the stored hashes cannot be checked offline.
        this.hmacKey = hmac(properties.auth().jwtSecret().getBytes(StandardCharsets.UTF_8), "email-otp-v1");
    }

    /** Queues a code for {@code email} (already normalised). Returns at once whatever happens. */
    void requestCode(String email) {
        background.submit(() -> {
            try {
                createCode(email).ifPresent(code -> send(email, code));
            } catch (RuntimeException e) {
                log.error("otp_request_failed email={} ({})", EmailAddresses.mask(email), e.getClass().getSimpleName());
            }
        });
    }

    void requestPinCode(String email) {
        background.submit(() -> {
            try {
                createCode(email, "PIN_RESET").ifPresent(code -> mail.send(new MailSender.OutgoingMail(email,
                        "Mã đặt lại PIN Secure Shark", "Mã đặt lại PIN của bạn là " + code
                        + ". Mã có hiệu lực trong " + config.ttl().toMinutes()
                        + " phút. Không chia sẻ mã này.", "<p>Mã đặt lại PIN của bạn là <b>" + code
                        + "</b>. Không chia sẻ mã này.</p>")));
            } catch (RuntimeException e) {
                log.error("pin_otp_request_failed error={}", e.getClass().getSimpleName());
            }
        });
    }

    /** Called inside PinService's transaction, which commits failed guesses as well as success. */
    boolean consumePinCode(String email, String code) {
        if (code == null || !code.matches("[0-9]{6}")) return false;
        Instant now = Instant.now();
        var live = otps.findActive(email, "PIN_RESET", now, config.maxAttempts());
        if (live.isEmpty()) return false;
        EmailOtpEntity otp = live.get();
        if (!MessageDigest.isEqual(hash(email, code).getBytes(StandardCharsets.US_ASCII),
                otp.getCodeHash().getBytes(StandardCharsets.US_ASCII))) {
            otps.countFailure(otp.getId());
            return false;
        }
        return otps.consume(otp.getId(), now) == 1;
    }

    /**
     * Checks {@code code} against the live code of {@code email} without using it up, so the app can
     * confirm the code before asking for the new password. A wrong guess counts towards the attempt
     * limit exactly like a wrong reset, so checking first gives an attacker no extra tries.
     */
    void verify(String email, String code) {
        Instant now = Instant.now();
        Boolean valid = transaction.execute(status -> {
            Optional<EmailOtpEntity> live = otps.findActive(email, EmailOtpEntity.RESET, now, config.maxAttempts());
            if (users.findByEmail(email).isEmpty() || live.isEmpty()) {
                return false;
            }
            EmailOtpEntity otp = live.get();
            if (!MessageDigest.isEqual(hash(email, code).getBytes(StandardCharsets.US_ASCII),
                    otp.getCodeHash().getBytes(StandardCharsets.US_ASCII))) {
                otps.countFailure(otp.getId());
                return false;
            }
            return true;
        });
        if (!Boolean.TRUE.equals(valid)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_INVALID", "The code is wrong or has expired.");
        }
    }

    /**
     * Sets a new password if {@code code} is the live code of {@code email}. Proves ownership of the
     * address, so the email becomes verified, every session ends and any login lock is lifted.
     */
    void reset(String email, String code, String newPassword) {
        String newHash = passwords.encode(newPassword);
        Instant now = Instant.now();
        Outcome outcome = transaction.execute(status -> {
            Optional<UserEntity> user = users.findByEmail(email);
            Optional<EmailOtpEntity> live = otps.findActive(email, EmailOtpEntity.RESET, now, config.maxAttempts());
            if (user.isEmpty() || live.isEmpty()) {
                return Outcome.INVALID;
            }
            EmailOtpEntity otp = live.get();
            if (!MessageDigest.isEqual(hash(email, code).getBytes(StandardCharsets.US_ASCII),
                    otp.getCodeHash().getBytes(StandardCharsets.US_ASCII))) {
                otps.countFailure(otp.getId());
                return Outcome.INVALID;
            }
            if (otps.consume(otp.getId(), now) == 0) {
                return Outcome.INVALID;
            }
            // consume() cleared the persistence context, so load the account again before changing it.
            UserEntity account = users.findById(user.get().getId()).orElseThrow();
            account.changePassword(newHash, now);
            account.markEmailVerified(now);
            users.saveAndFlush(account);
            int revoked = refreshTokens.revokeAllForUser(account.getId(), "PASSWORD_RESET");
            log.info("password_reset user={} sessionsRevoked={}", account.getId(), revoked);
            // Sent after commit to the devices still registered: a warning in case it was not the owner.
            notifications.publish(account.getId(), NotificationType.SECURITY_PASSWORD_CHANGED);
            return Outcome.RESET;
        });
        if (outcome != Outcome.RESET) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_INVALID", "The code is wrong or has expired.");
        }
        lockout.unlock(email);
    }

    private enum Outcome { RESET, INVALID }

    /** Creates and stores a new code, or empty when none may be sent now (no account, cooldown, daily cap). */
    Optional<String> createCode(String email) {
        return createCode(email, EmailOtpEntity.RESET);
    }

    private Optional<String> createCode(String email, String purpose) {
        return transaction.execute(status -> {
            if (users.findByEmail(email).isEmpty()) {
                return Optional.<String>empty();
            }
            Instant now = Instant.now();
            // Serialize code issuance for an address, including concurrent resend requests.
            users.findByEmail(email).ifPresent(user -> users.lockById(user.getId()));
            Optional<EmailOtpEntity> latest = otps.findFirstByEmailAndPurposeOrderByCreatedAtDesc(email, purpose);
            if (latest.isPresent() && latest.get().getCreatedAt().isAfter(now.minus(config.resendCooldown()))) {
                log.info("otp_skipped reason=cooldown email={}", EmailAddresses.mask(email));
                return Optional.<String>empty();
            }
            if (otps.countByEmailAndPurposeAndCreatedAtAfter(email, purpose, now.minus(Duration.ofDays(1)))
                    >= config.maxPerDay()) {
                log.info("otp_skipped reason=daily_cap email={}", EmailAddresses.mask(email));
                return Optional.<String>empty();
            }
            otps.retireOpen(email, purpose, now);
            String code = String.format("%06d", RANDOM.nextInt(1_000_000));
            otps.save(new EmailOtpEntity(email, purpose, hash(email, code), now.plus(config.ttl()), now));
            return Optional.of(code);
        });
    }

    private void send(String email, String code) {
        long minutes = config.ttl().toMinutes();
        String text = "Mã đặt lại mật khẩu Secure Shark của bạn là: " + code + "\n\n"
                + "Mã có hiệu lực trong " + minutes + " phút và chỉ dùng được một lần.\n"
                + "Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này. Không chia sẻ mã cho bất kỳ ai.";
        String html = "<p>Mã đặt lại mật khẩu <b>Secure Shark</b> của bạn là:</p>"
                + "<p style=\"font-size:28px;font-weight:bold;letter-spacing:6px\">" + code + "</p>"
                + "<p>Mã có hiệu lực trong " + minutes + " phút và chỉ dùng được một lần.</p>"
                + "<p>Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này. Không chia sẻ mã cho bất kỳ ai.</p>";
        try {
            mail.send(new MailSender.OutgoingMail(email, "Mã đặt lại mật khẩu Secure Shark", text, html));
            log.info("otp_sent email={}", EmailAddresses.mask(email));
        } catch (RuntimeException e) {
            log.error("mail_send_failed email={} ({}: {})", EmailAddresses.mask(email), e.getClass().getSimpleName(), e.getMessage());
        }
    }

    private String hash(String email, String code) {
        return HexFormat.of().formatHex(hmac(hmacKey, email + ":" + code));
    }

    private static byte[] hmac(byte[] key, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        background.shutdown();
        background.awaitTermination(10, TimeUnit.SECONDS);
    }
}
