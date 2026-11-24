package com.scamintervention.platform.features.auth;

import java.text.Normalizer;
import java.util.Optional;

/** Display names: NFC-normalised, trimmed, 1-80 characters, no control or format characters. */
public final class DisplayNames {

    static final int MAX_LENGTH = 80;

    private DisplayNames() {
    }

    /** The cleaned name, or empty when it is not acceptable. */
    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String name = Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
        int length = name.codePointCount(0, name.length());
        boolean unsafe = name.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT);
        return length >= 1 && length <= MAX_LENGTH && !unsafe ? Optional.of(name) : Optional.empty();
    }
}
