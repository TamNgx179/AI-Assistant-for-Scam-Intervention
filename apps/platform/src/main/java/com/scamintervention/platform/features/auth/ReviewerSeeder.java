package com.scamintervention.platform.features.auth;

import java.time.Instant;
import java.util.UUID;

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
 * The only way a REVIEWER exists: on api startup, REVIEWER_PHONE + REVIEWER_PASSWORD create that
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
            log.info("Reviewer seed skipped: REVIEWER_PHONE / REVIEWER_PASSWORD not set");
            return;
        }
        String phone = PhoneNumbers.normalize(reviewer.phone())
                .orElseThrow(() -> new IllegalStateException("REVIEWER_PHONE is not a valid Vietnamese mobile number"));
        PasswordPolicy.violation(reviewer.password()).ifPresent(code -> {
            throw new IllegalStateException("REVIEWER_PASSWORD does not meet the password policy: " + code);
        });
        Instant now = Instant.now();
        String hash = passwords.encode(reviewer.password());
        users.findByPhoneE164(phone).ifPresentOrElse(existing -> {
            existing.changePassword(hash, now);
            existing.changeRole(Role.REVIEWER, now);
        }, () -> users.save(new UserEntity(UUID.randomUUID(), phone, hash, "Reviewer", Role.REVIEWER, 0, now)));
        log.info("Reviewer account seeded ({})", PhoneNumbers.mask(phone));
    }
}
