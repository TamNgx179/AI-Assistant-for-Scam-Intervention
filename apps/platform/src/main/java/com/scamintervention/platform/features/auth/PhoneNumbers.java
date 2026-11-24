package com.scamintervention.platform.features.auth;

import java.util.Optional;
import java.util.regex.Pattern;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberType;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;

/**
 * Vietnamese mobile numbers only, normalised to E.164 with Google's libphonenumber metadata (no
 * hand-kept prefix list). "0912 345 678", "+84912345678" and "84912345678" are the same number.
 */
public final class PhoneNumbers {

    static final int MAX_INPUT_LENGTH = 20;
    private static final String REGION = "VN";
    private static final int VIETNAM_CODE = 84;
    /** Digits plus the usual separators people type; anything else is rejected before parsing. */
    private static final Pattern ALLOWED = Pattern.compile("[0-9+ ().-]+");
    private static final PhoneNumberUtil UTIL = PhoneNumberUtil.getInstance();

    private PhoneNumbers() {
    }

    /** The E.164 form of a valid Vietnamese mobile number, or empty. */
    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String input = raw.strip();
        if (input.isEmpty() || input.length() > MAX_INPUT_LENGTH || !ALLOWED.matcher(input).matches()) {
            return Optional.empty();
        }
        // "84912345678" without "+" is a Vietnamese number written internationally.
        if (input.startsWith("84") && input.replaceAll("\\D", "").length() == 11) {
            input = "+" + input;
        }
        try {
            PhoneNumber number = UTIL.parse(input, REGION);
            if (number.getCountryCode() != VIETNAM_CODE
                    || !UTIL.isValidNumber(number)
                    || UTIL.getNumberType(number) != PhoneNumberType.MOBILE) {
                return Optional.empty();
            }
            return Optional.of(UTIL.format(number, PhoneNumberFormat.E164));
        } catch (NumberParseException e) {
            return Optional.empty();
        }
    }

    /** "+84912345678" -> "0912***678": enough for the owner to recognise, useless to others. */
    public static String mask(String e164) {
        String national = "0" + e164.substring(3);
        return national.substring(0, 4) + "***" + national.substring(national.length() - 3);
    }
}
