package com.scamintervention.platform.features.auth;

import com.scamintervention.platform.common.web.ApiException;
import org.springframework.http.HttpStatus;

/** Six ASCII digits with predictable repeated and consecutive sequences excluded. */
final class PinPolicy {
    private PinPolicy() { }

    static void validate(String pin) {
        if (pin == null || !pin.matches("[0-9]{6}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Enter a six-digit PIN.");
        }
        if (pin.substring(0, 2).repeat(3).equals(pin) || pin.substring(0, 3).repeat(2).equals(pin)
                || "0123456789".contains(pin) || "9876543210".contains(pin)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PIN_TOO_WEAK", "Choose a less predictable PIN.");
        }
    }
}
