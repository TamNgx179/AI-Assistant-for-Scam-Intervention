package com.scamintervention.platform.features.review;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Set;
import com.scamintervention.platform.common.web.ApiException;
import org.springframework.http.HttpStatus;

/** Canonical filters shared by staff list and statistics. Values are always bound, never SQL. */
public record ReviewFilter(String status, String risk, Instant from, Instant to) {
    public static ReviewFilter parse(String status, String risk, String from, String to) {
        String s = normalize(status), r = normalize(risk);
        if (s != null && !Set.of("HELD", "RELEASED", "CANCELLED", "EXPIRED").contains(s)) throw invalid("status");
        if (r != null && !Set.of("LOW", "MEDIUM", "HIGH", "UNKNOWN").contains(r)) throw invalid("risk");
        Instant start = instant(from, "from"), end = instant(to, "to");
        if (start != null && end != null && !start.isBefore(end)) throw invalid("to");
        return new ReviewFilter(s, r, start, end);
    }

    public String fingerprint(int limit) {
        String canonical = String.join("|", String.valueOf(status), String.valueOf(risk),
                String.valueOf(from), String.valueOf(to), Integer.toString(limit));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static String normalize(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    private static Instant instant(String value, String field) {
        String normalized = normalize(value);
        if (normalized == null) return null;
        try { return OffsetDateTime.parse(normalized).toInstant(); }
        catch (java.time.DateTimeException e) { throw invalid(field); }
    }
    private static ApiException invalid(String field) {
        return new ApiException(HttpStatus.BAD_REQUEST, "REVIEW_FILTER_INVALID", "The review filter is not valid.")
                .withProperty("field", field);
    }
}
