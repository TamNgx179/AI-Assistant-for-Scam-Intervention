package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** P4c rule 1 / EC-1 / EC-2 at unit level. */
class EmailAddressesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "user@example.com                | user@example.com",
        "'  User@Example.COM  '          | user@example.com",
        "first.last+tag@mail.example.vn  | first.last+tag@mail.example.vn",
        "o'brien@example.org             | o'brien@example.org",
        "a@b-c.io                        | a@b-c.io",
        "user@xn--bcher-kva.example      | user@xn--bcher-kva.example",
        "user@sub.domain.xn--p1ai        | user@sub.domain.xn--p1ai"
    })
    void acceptsAndNormalises(String raw, String expected) {
        assertThat(EmailAddresses.normalize(raw)).hasValue(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "plain", "@example.com", "user@", "a@@example.com", "a@b@example.com",
        "user@localhost", "user@example", "user@example.c", "user@example.123", ".user@example.com", "user.@example.com",
        "us..er@example.com", "us er@example.com", "user@exa mple.com", "user@-example.com", "user@example-.com",
        "user@example..com", "user@.example.com", "\"quoted\"@example.com", "user@[127.0.0.1]", "ngườidùng@example.com",
        "user@ví-dụ.vn", "user\t@example.com", "user@exam\u0000ple.com"})
    void rejects(String raw) {
        assertThat(EmailAddresses.normalize(raw)).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void lengthLimits() {
        String local64 = "a".repeat(64);
        assertThat(EmailAddresses.normalize(local64 + "@example.com")).isPresent();
        assertThat(EmailAddresses.normalize(local64 + "a@example.com")).isEmpty();

        String domain = "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63) + ".com"; // 195
        String exactly254 = "e".repeat(254 - domain.length() - 1) + "@" + domain;
        assertThat(exactly254).hasSize(254);
        assertThat(EmailAddresses.normalize(exactly254)).isPresent();
        assertThat(EmailAddresses.normalize("e" + exactly254)).isEmpty();
        assertThat(EmailAddresses.normalize("user@" + "x".repeat(64) + ".com")).as("label over 63").isEmpty();
    }

    @org.junit.jupiter.api.Test
    void maskKeepsOnlyTheFirstCharacterAndTheDomain() {
        assertThat(EmailAddresses.mask("minh@example.com")).isEqualTo("m***@example.com");
        assertThat(EmailAddresses.mask(null)).isEqualTo("***");
        assertThat(EmailAddresses.mask("broken")).isEqualTo("***");
    }
}
