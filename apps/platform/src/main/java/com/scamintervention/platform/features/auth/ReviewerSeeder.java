package com.scamintervention.platform.features.auth;

import java.time.Instant;
import java.util.Optional;

import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way a REVIEWER or an ADMIN exists: on api startup, REVIEWER_EMAIL + REVIEWER_PASSWORD
 * and ADMIN_EMAIL + ADMIN_PASSWORD create those accounts (or reset their password and role). Kept
 * out of migrations so no password hash lives in git. A pair left unset is skipped. Invalid values,
 * or the same email for both roles, stop startup.
 */
@Component
@Profile("api")
class ReviewerSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ReviewerSeeder.class);

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final AppProperties.StaffAccount reviewer;
    private final AppProperties.StaffAccount admin;

    ReviewerSeeder(UserRepository users, PasswordEncoder passwords, AppProperties properties) {
        this.users = users;
        this.passwords = passwords;
        this.reviewer = properties.auth().reviewer();
        this.admin = properties.auth().admin();
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Optional<String> reviewerEmail = seed(reviewer, Role.REVIEWER, "REVIEWER");
        Optional<String> adminEmail = admin.configured() ? Optional.of(email(admin, "ADMIN")) : Optional.empty();
        if (reviewerEmail.isPresent() && reviewerEmail.equals(adminEmail)) {
            throw new IllegalStateException("REVIEWER_EMAIL and ADMIN_EMAIL must be different accounts");
        }
        seed(admin, Role.ADMIN, "ADMIN");
    }

    private Optional<String> seed(AppProperties.StaffAccount account, Role role, String prefix) {
        if (!account.configured()) {
            log.info("{} seed skipped: {}_EMAIL / {}_PASSWORD not set", prefix, prefix, prefix);
            return Optional.empty();
        }
        String email = email(account, prefix);
        PasswordPolicy.violation(account.password()).ifPresent(code -> {
            throw new IllegalStateException(prefix + "_PASSWORD does not meet the password policy: " + code);
        });
        Instant now = Instant.now();
        String hash = passwords.encode(account.password());
        users.findByEmail(email).ifPresentOrElse(existing -> {
            existing.changePassword(hash, now);
            existing.changeRole(role, now);
            existing.markEmailVerified(now);
        }, () -> {
            UserEntity created = UserEntity.withPassword(email, null,
                    AccountNumbers.generate(users::existsByAccountNumber), hash, role, 0, now);
            created.markEmailVerified(now);
            users.save(created);
        });
        log.info("{} account seeded ({})", prefix, EmailAddresses.mask(email));
        return Optional.of(email);
    }

    private static String email(AppProperties.StaffAccount account, String prefix) {
        return EmailAddresses.normalize(account.email())
                .orElseThrow(() -> new IllegalStateException(prefix + "_EMAIL is not a valid email address"));
    }
}
