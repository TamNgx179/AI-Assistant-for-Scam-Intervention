package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.scamintervention.platform.it.ApiIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** EC-11: a retired account number counts as taken, so it is never issued to a new account. */
@ApiIntegrationTest
class AccountNumberRetirementIT {

    @Autowired
    AuthService auth;

    @Autowired
    Reservations reservations;

    @Test
    void aRetiredNumberIsNeverIssuedAgain() {
        String number = "9" + Long.toString(100_000_000L + System.nanoTime() % 899_999_999L);
        assertThat(AccountNumbers.isValid(number)).isTrue();
        assertThat(auth.accountNumberUnavailable(number)).isFalse();

        reservations.retireAccountNumber(number, Instant.now());

        assertThat(auth.accountNumberUnavailable(number)).isTrue();
        assertThat(AccountNumbers.generate(candidate -> candidate.equals(number) || auth.accountNumberUnavailable(candidate)))
                .isNotEqualTo(number);
    }
}
