package com.scamintervention.platform.features.auth;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Usernames: trimmed, lower case, 3-30 of {@code a-z 0-9 . _}, starting with a letter, no
 * {@code ..}, not ending with {@code .}, and not a name that could pass for the app or its staff.
 */
public final class Usernames {

    private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9._]{2,29}");
    static final Set<String> RESERVED = Set.of("admin", "administrator", "root", "support", "help", "system", "fraud",
            "frauddetection", "security", "reviewer", "bank", "official", "staff", "null", "undefined",
            "secureshark", "secure.shark", "secure_shark", "shark");

    private Usernames() {
    }

    /** The normalised username, or empty when it is not acceptable. */
    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String name = raw.strip().toLowerCase(Locale.ROOT);
        boolean ok = FORMAT.matcher(name).matches() && !name.contains("..") && !name.endsWith(".")
                && !RESERVED.contains(name);
        return ok ? Optional.of(name) : Optional.empty();
    }
}
