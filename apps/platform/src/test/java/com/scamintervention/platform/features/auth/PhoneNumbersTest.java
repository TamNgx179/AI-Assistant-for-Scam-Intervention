package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** EC-1 / EC-2: one canonical form per mobile number; everything else rejected. */
class PhoneNumbersTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "0912345678", "0912 345 678", "0912.345.678", "0912-345-678", "(091) 234-5678",
        "+84912345678", "+84 912 345 678", "84912345678", "  0912345678  "
    })
    void everyCommonWayOfWritingTheNumberIsTheSameNumber(String raw) {
        assertThat(PhoneNumbers.normalize(raw)).hasValue("+84912345678");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0321234567", "0362345678", "0701234567", "0812345678", "0888123456", "0961234567"})
    void otherVietnameseMobilePrefixesAreAccepted(String raw) {
        assertThat(PhoneNumbers.normalize(raw)).isPresent().get().asString().startsWith("+84");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "   ",
        "02438251234",        // Hanoi landline
        "02838123456",        // Ho Chi Minh City landline
        "+14155552671",       // US number
        "+6591234567",        // Singapore mobile
        "091234567",          // one digit short
        "09123456789",        // one digit too many
        "0912abc678",         // letters
        "0912345678;DROP",    // injection-looking junk
        "１２３４５６７８９０", // full-width digits
        "+84 912 345 678 123 456 789" // over 20 characters
    })
    void anythingThatIsNotAVietnameseMobileIsRejected(String raw) {
        assertThat(PhoneNumbers.normalize(raw)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+84912345678"})
    void maskKeepsOnlyTheFirstFourAndLastThreeDigits(String e164) {
        assertThat(PhoneNumbers.mask(e164)).isEqualTo("0912***678");
    }
}
