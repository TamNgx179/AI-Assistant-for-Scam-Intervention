package com.scamintervention.platform.features.auth;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.auth.dto.DeleteAccountRequest;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes the caller's account for good. The user row goes; foreign keys remove its sessions,
 * devices, payees (both directions) and avatar. What stays is only what stops impersonation: the
 * account number is retired forever and the username is held for 30 days with no owner.
 */
@Service
@Profile("api")
class AccountDeletionService {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    private final UserRepository users;
    private final Reservations reservations;
    private final PasswordEncoder passwords;
    private final AuthService auth;
    private final TransactionTemplate transaction;

    AccountDeletionService(UserRepository users, Reservations reservations, PasswordEncoder passwords,
            AuthService auth, TransactionTemplate transaction) {
        this.users = users;
        this.reservations = reservations;
        this.passwords = passwords;
        this.auth = auth;
        this.transaction = transaction;
    }

    void delete(UUID userId, DeleteAccountRequest request) {
        UserEntity user = ProfileService.load(users, userId);
        auth.sensitiveLimit("account-delete-user", userId);
        if (!confirmed(user, request)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DELETION_CONFIRMATION_INVALID",
                    user.getPasswordHash() != null ? "The password is incorrect."
                            : "Type your username (or email) exactly to confirm.");
        }
        transaction.executeWithoutResult(status -> {
            UserEntity current = ProfileService.load(users, userId);
            Instant now = Instant.now();
            reservations.retireAccountNumber(current.getAccountNumber(), now);
            if (current.getUsername() != null) {
                reservations.holdUsername(current.getUsername(), null, now);
            }
            users.delete(current);
            users.flush();
        });
        log.info("account_deleted user={}", userId);
    }

    private boolean confirmed(UserEntity user, DeleteAccountRequest request) {
        if (user.getPasswordHash() != null) {
            String password = request.password();
            return password != null && password.getBytes(StandardCharsets.UTF_8).length <= PasswordPolicy.MAX_BYTES
                    && passwords.matches(password, user.getPasswordHash());
        }
        String typed = request.confirmation() == null ? "" : request.confirmation().strip().toLowerCase(Locale.ROOT);
        if (typed.startsWith("@")) {
            typed = typed.substring(1);
        }
        String expected = user.getUsername() != null ? user.getUsername() : user.getEmail();
        return !typed.isEmpty() && typed.equals(expected);
    }
}
