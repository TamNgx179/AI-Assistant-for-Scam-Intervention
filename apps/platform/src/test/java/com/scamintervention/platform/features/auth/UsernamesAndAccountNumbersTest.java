package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** P5 rule 1 / rule 2 at unit level: username rules, account numbers and the QR payload. */
class UsernamesAndAccountNumbersTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minhtam            | minhtam",
        "'  MinhTam  '      | minhtam",
        "tam.nguyen_92      | tam.nguyen_92",
        "abc                | abc",
        "a23456789012345678901234567890 | a23456789012345678901234567890"
    })
    void acceptsAndNormalises(String raw, String expected) {
        assertThat(Usernames.normalize(raw)).hasValue(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ab", "1abc", "_abc", ".abc", "a..b", "abc.", "có.dấu", "a b", "abc-def", "abc@x",
        "a234567890123456789012345678901", "admin", "Support", "FraudDetection", "reviewer", "@minhtam"})
    void rejects(String raw) {
        assertThat(Usernames.normalize(raw)).isEmpty();
    }

    @Test
    void accountNumbersAreTenDigitsWithoutLeadingZeroAndDistinct() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2_000; i++) {
            String number = AccountNumbers.generate(seen::contains);
            assertThat(number).matches("[1-9][0-9]{9}");
            assertThat(seen.add(number)).isTrue();
        }
    }

    @Test
    void generationRetriesOnAClashAndGivesUpAfterFiveTries() {
        AtomicInteger calls = new AtomicInteger();
        String number = AccountNumbers.generate(candidate -> calls.incrementAndGet() < 3);
        assertThat(number).matches("[1-9][0-9]{9}");
        assertThat(calls).hasValue(3);

        assertThatThrownBy(() -> AccountNumbers.generate(candidate -> true)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theQrPayloadCarriesExactlyOneAccountNumber() {
        String payload = AccountNumbers.qrPayload("1234567890");

        assertThat(payload).isEqualTo("frauddetection://pay?account=1234567890");
        assertThat(AccountNumbers.fromQr(payload)).hasValue("1234567890");
        for (String bad : new String[] {"frauddetection://pay?account=0123456789", "frauddetection://pay?account=123",
            "frauddetection://pay?account=1234567890&account=9876543210", "otherapp://pay?account=1234567890",
            "https://evil.example/frauddetection://pay?account=1234567890"}) {
            assertThat(AccountNumbers.fromQr(bad)).as(bad).isEmpty();
        }
    }

    @Test
    void maskKeepsOnlyTheLastFourDigits() {
        assertThat(AccountNumbers.mask("1234567890")).isEqualTo("******7890");
    }
}
