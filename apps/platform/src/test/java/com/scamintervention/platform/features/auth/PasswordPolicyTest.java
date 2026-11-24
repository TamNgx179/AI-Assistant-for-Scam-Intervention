package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** EC-3: the password rule, including the BCrypt 72-byte limit; plus display-name rules. */
class PasswordPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"abcdefg1", "matkhau2024", "Mật khẩu 1", "1234567a", "pass word 9", "a1b2c3d4e5f6"})
    void acceptablePasswords(String password) {
        assertThat(PasswordPolicy.violation(password)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "abc1234       | PASSWORD_TOO_SHORT",
        "abcdefgh      | PASSWORD_NEEDS_DIGIT",
        "12345678      | PASSWORD_NEEDS_LETTER",
        "'!@#$%^&*'    | PASSWORD_NEEDS_LETTER",
        "' abcdefg1'   | PASSWORD_INVALID_CHARACTERS",
        "'abcdefg1 '   | PASSWORD_INVALID_CHARACTERS"
    })
    void eachBrokenRuleHasItsOwnCode(String password, String code) {
        assertThat(PasswordPolicy.violation(password)).hasValue(code);
    }

    @Test
    void controlCharactersAreRejected() {
        assertThat(PasswordPolicy.violation("abc\u0000defg1")).hasValue("PASSWORD_INVALID_CHARACTERS");
        assertThat(PasswordPolicy.violation("abc\ndefg12")).hasValue("PASSWORD_INVALID_CHARACTERS");
    }

    @Test
    void nullIsTooShort() {
        assertThat(PasswordPolicy.violation(null)).hasValue("PASSWORD_TOO_SHORT");
    }

    @Test
    void limitIsSeventyTwoUtf8BytesNotSeventyTwoCharacters() {
        String ascii72 = "a1" + "x".repeat(70);
        assertThat(PasswordPolicy.violation(ascii72)).isEmpty();
        assertThat(PasswordPolicy.violation(ascii72 + "y")).hasValue("PASSWORD_TOO_LONG");

        // 30 Vietnamese letters with stacked diacritics: 30 characters but 90 bytes in UTF-8.
        String vietnamese = "ặ".repeat(30) + "1";
        assertThat(vietnamese.length()).isLessThan(72);
        assertThat(PasswordPolicy.utf8Bytes(vietnamese)).isGreaterThan(72);
        assertThat(PasswordPolicy.violation(vietnamese)).hasValue("PASSWORD_TOO_LONG");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "'  Nguyễn Văn A  ' | Nguyễn Văn A",
        "A                  | A"
    })
    void displayNamesAreTrimmedAndNormalised(String raw, String expected) {
        assertThat(DisplayNames.normalize(raw)).hasValue(expected);
    }

    @Test
    void decomposedVietnameseIsStoredComposed() {
        String decomposed = "Nguyễn"; // e + combining circumflex + combining tilde
        assertThat(DisplayNames.normalize(decomposed)).hasValue("Nguyễn");
    }

    @Test
    void invalidDisplayNames() {
        assertThat(DisplayNames.normalize(null)).isEmpty();
        assertThat(DisplayNames.normalize("   ")).isEmpty();
        assertThat(DisplayNames.normalize("x".repeat(81))).isEmpty();
        assertThat(DisplayNames.normalize("x".repeat(80))).isPresent();
        assertThat(DisplayNames.normalize("bad\u0007name")).isEmpty();
        assertThat(DisplayNames.normalize("hidden​join")).isEmpty(); // zero-width space (format char)
    }
}
