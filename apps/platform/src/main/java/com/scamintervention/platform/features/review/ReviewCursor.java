package com.scamintervention.platform.features.review;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import com.scamintervention.platform.common.web.ApiException;
import org.springframework.http.HttpStatus;

/** Opaque navigation position, not an authorization token or a historical snapshot. */
public record ReviewCursor(Instant createdAt, UUID id) {
    public static ReviewCursor parse(String raw, ReviewFilter filter, int limit) {
        if (raw == null || raw.isBlank()) return null;
        try {
            if (raw.length() > 512) throw new IllegalArgumentException();
            String[] parts = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 4 || !"1".equals(parts[0]) || !filter.fingerprint(limit).equals(parts[3])) {
                throw new IllegalArgumentException();
            }
            return new ReviewCursor(Instant.parse(parts[1]), UUID.fromString(parts[2]));
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "REVIEW_CURSOR_INVALID", "The review cursor is not valid.");
        }
    }
    public String encode(ReviewFilter filter, int limit) {
        String value = "1|" + createdAt + "|" + id + "|" + filter.fingerprint(limit);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
