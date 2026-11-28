package com.scamintervention.platform.common.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counters in Redis: one atomic Lua call increments the key, sets its expiry on the
 * first hit and returns the remaining window. Keys are hashed, so no phone number or IP is
 * stored in Redis. When Redis is down or slower than its 200 ms timeout the limit is skipped
 * (fail open, docs/spec.md rule 16) and {@code redis_degraded} is logged.
 */
@Component
public class RedisRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> HIT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            local ttl = redis.call('PTTL', KEYS[1])
            return {count, ttl}
            """, List.class);

    private final StringRedisTemplate redis;

    public RedisRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * Counts one request for {@code subject} in {@code bucket}.
     *
     * @return how long to wait when the limit is exceeded, empty when the request may proceed
     */
    public Optional<Duration> hit(String bucket, String subject, int limit, Duration window) {
        return check(bucket, subject, limit, window).retryAfter();
    }

    public record Result(boolean degraded, Optional<Duration> retryAfter) { }

    public Result check(String bucket, String subject, int limit, Duration window) {
        String key = "rl:" + bucket + ":" + hash(subject);
        try {
            List<?> result = redis.execute(HIT, List.of(key), Long.toString(window.toMillis()));
            long count = ((Number) result.get(0)).longValue();
            long ttlMillis = ((Number) result.get(1)).longValue();
            return new Result(false, count > limit
                    ? Optional.of(Duration.ofMillis(ttlMillis > 0 ? ttlMillis : window.toMillis())) : Optional.empty());
        } catch (DataAccessException e) {
            log.warn("redis_degraded feature=rate_limit bucket={} ({})", bucket, e.getClass().getSimpleName());
            return new Result(true, Optional.empty());
        }
    }

    /** SHA-256 hex: keeps personal data out of Redis keys while staying stable per subject. */
    public static String hash(String subject) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
