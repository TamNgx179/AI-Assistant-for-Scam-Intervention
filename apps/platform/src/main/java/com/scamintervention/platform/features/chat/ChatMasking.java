package com.scamintervention.platform.features.chat;

import com.scamintervention.platform.common.text.TextMasking;

/** Chat text as it may reach the AI (P18); the rules are shared with the assistant in {@link TextMasking}. */
final class ChatMasking {

    private ChatMasking() {
    }

    static String mask(String text) {
        return TextMasking.mask(text);
    }
}
