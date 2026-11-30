package com.scamintervention.platform.common.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes what must never reach the AI from free text (P18 chat, P19 assistant): e-mail addresses,
 * any run of 9 or more digits even when split by spaces, dots or dashes (account, card and phone
 * numbers), and the path and query of links (the host is kept as a signal).
 */
public final class TextMasking {

    private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}.-]+\\.[\\p{L}]{2,}");
    private static final Pattern URL = Pattern.compile("(?i)\\b(https?://)?((?:[a-z0-9-]+\\.)+[a-z]{2,})(/[^\\s]*)?");
    /** Digits with optional single separators between them, at least 9 digits in total. */
    private static final Pattern DIGITS = Pattern.compile("\\d(?:[ .\\-]?\\d){8,}");

    private TextMasking() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String out = EMAIL.matcher(text).replaceAll("[EMAIL]");
        Matcher url = URL.matcher(out);
        StringBuilder links = new StringBuilder();
        while (url.find()) {
            boolean looksLikeLink = url.group(1) != null || url.group(3) != null || url.group(2).startsWith("www.");
            url.appendReplacement(links, Matcher.quoteReplacement(looksLikeLink ? "[LINK " + url.group(2).toLowerCase() + "]" : url.group()));
        }
        url.appendTail(links);
        return DIGITS.matcher(links.toString()).replaceAll("[SO]");
    }
}
