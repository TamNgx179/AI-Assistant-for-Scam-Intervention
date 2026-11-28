package com.scamintervention.platform.features.auth;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Registration password rule: 8-72 characters and at most 72 UTF-8 bytes (BCrypt ignores
 * anything after byte 72, and Vietnamese letters take 2-3 bytes), at least one letter and one
 * digit, no leading/trailing whitespace, no control characters.
 */
public final class PasswordPolicy {

    static final int MIN_LENGTH = 8;
    static final int MAX_BYTES = 72;

    private PasswordPolicy() {
    }

    /** The first rule broken, as a stable error code, or empty when the password is acceptable. */
    public static Optional<String> violation(String password) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return Optional.of("PASSWORD_TOO_SHORT");
        }
        if (password.codePointCount(0, password.length()) > MAX_BYTES || utf8Bytes(password) > MAX_BYTES) {
            return Optional.of("PASSWORD_TOO_LONG");
        }
        if (!password.equals(password.strip()) || password.codePoints().anyMatch(Character::isISOControl)) {
            return Optional.of("PASSWORD_INVALID_CHARACTERS");
        }
        if (password.codePoints().noneMatch(Character::isLetter)) {
            return Optional.of("PASSWORD_NEEDS_LETTER");
        }
        if (password.codePoints().noneMatch(Character::isDigit)) {
            return Optional.of("PASSWORD_NEEDS_DIGIT");
        }
        return Optional.empty();
    }

    static int utf8Bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
