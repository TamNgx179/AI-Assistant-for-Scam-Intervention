package com.scamintervention.platform.features.notification;

/** Logging helper: a registration token is a credential for pushing to a phone, so only its tail is logged. */
final class PushTokens {

    private PushTokens() {
    }

    static String suffix(String token) {
        if (token == null) {
            return "";
        }
        return token.length() <= 8 ? "" : token.substring(token.length() - 8);
    }
}
