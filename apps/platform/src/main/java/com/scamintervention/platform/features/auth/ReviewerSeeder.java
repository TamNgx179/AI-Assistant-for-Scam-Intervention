package com.scamintervention.platform.features.auth;

import java.time.Instant;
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
 * The only way a REVIEWER exists: on api startup, REVIEWER_EMAIL + REVIEWER_PASSWORD create that
 * account (or reset its password and role). Kept out of migrations so no password hash lives in
 * git. Both unset: nothing happens. Invalid values stop startup.
 */
@Component
@Profile("api")
class ReviewerSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ReviewerSeeder.class);

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final AppProperties.Reviewer reviewer;

    ReviewerSeeder(UserRepository users, PasswordEncoder passwords, AppProperties properties) {
        this.users = users;
        this.passwords = passwords;
        this.reviewer = properties.auth().reviewer();
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!reviewer.configured()) {
            log.info("Reviewer seed skipped: REVIEWER_EMAIL / REVIEWER_PASSWORD not set");
            return;
        }
        String email = EmailAddresses.normalize(reviewer.email())
                .orElseThrow(() -> new IllegalStateException("REVIEWER_EMAIL is not a valid email address"));
        PasswordPolicy.violation(reviewer.password()).ifPresent(code -> {
            throw new IllegalStateException("REVIEWER_PASSWORD does not meet the password policy: " + code);
        });
        Instant now = Instant.now();
        String hash = passwords.encode(reviewer.password());
        users.findByEmail(email).ifPresentOrElse(existing -> {
            existing.changePassword(hash, now);
            existing.changeRole(Role.REVIEWER, now);
            existing.markEmailVerified(now);
        }, () -> {
            UserEntity created = UserEntity.withPassword(email, null,
                    AccountNumbers.generate(users::existsByAccountNumber), hash, "Reviewer", Role.REVIEWER, 0, now);
            created.markEmailVerified(now);
            users.save(created);
        });
        log.info("Reviewer account seeded ({})", EmailAddresses.mask(email));
    }
}
