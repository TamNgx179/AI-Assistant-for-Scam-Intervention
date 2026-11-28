package com.scamintervention.platform.features.auth;

import java.security.SecureRandom;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wallet account numbers (10 random digits, first 1-9) and the QR payload that carries one.
 * Random rather than sequential so that nobody can walk the number space to harvest names.
 */
public final class AccountNumbers {

    public static final String QR_PREFIX = "frauddetection://pay?account=";
    private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]{9}");
    private static final Pattern QR = Pattern.compile(Pattern.quote(QR_PREFIX) + "([0-9]{10})");
    private static final SecureRandom RANDOM = new SecureRandom();
    static final int MAX_ATTEMPTS = 5;

    private AccountNumbers() {
    }

    /** A fresh number for which {@code taken} is false. */
    static String generate(Predicate<String> taken) {
        for (int i = 0; i < MAX_ATTEMPTS; i++) {
            String candidate = Long.toString(1_000_000_000L + RANDOM.nextLong(9_000_000_000L));
            if (NUMBER.matcher(candidate).matches() && !taken.test(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a unique account number");
    }

    public static boolean isValid(String value) {
        return value != null && NUMBER.matcher(value).matches();
    }

    public static String qrPayload(String accountNumber) {
        return QR_PREFIX + accountNumber;
    }

    /** The account number inside our own QR payload, or empty for anything else. */
    static Optional<String> fromQr(String value) {
        Matcher matcher = QR.matcher(value);
        return matcher.matches() && isValid(matcher.group(1)) ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** For logs only: last four digits. */
    public static String mask(String accountNumber) {
        return accountNumber == null || accountNumber.length() < 4 ? "****" : "******" + accountNumber.substring(accountNumber.length() - 4);
    }
}
