package com.scamintervention.platform.features.auth;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Locks an email after N consecutive failed logins. Kept in Redis keyed by a hash of the
 * address, so emails without an account are counted and locked exactly like real ones and the
 * lock cannot be used to discover which emails are registered. Redis down: no lock (rule 16).
 */
@Component
class LoginLockout {

    private static final Logger log = LoggerFactory.getLogger(LoginLockout.class);

    /** KEYS: failures, lock. ARGV: max failures, lock ms. Returns remaining lock ms, 0 if not locked. */
    private static final RedisScript<Long> RECORD_FAILURE = RedisScript.of("""
            local failures = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            if failures >= tonumber(ARGV[1]) then
              redis.call('SET', KEYS[2], '1', 'PX', ARGV[2])
              redis.call('DEL', KEYS[1])
              return tonumber(ARGV[2])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final AppProperties.Lockout config;

    LoginLockout(StringRedisTemplate redis, AppProperties properties) {
        this.redis = redis;
        this.config = properties.auth().lockout();
    }

    /** Remaining lock time for this email, empty when it may try to log in. */
    Optional<Duration> lockedFor(String emailKey) {
        try {
            Long ttl = redis.getExpire(lockKey(emailKey), java.util.concurrent.TimeUnit.MILLISECONDS);
            return ttl != null && ttl > 0 ? Optional.of(Duration.ofMillis(ttl)) : Optional.empty();
        } catch (DataAccessException e) {
            degraded(e);
            return Optional.empty();
        }
    }

    void recordFailure(String emailKey) {
        try {
            redis.execute(RECORD_FAILURE, List.of(failuresKey(emailKey), lockKey(emailKey)),
                    Integer.toString(config.maxFailures()), Long.toString(config.duration().toMillis()));
        } catch (DataAccessException e) {
            degraded(e);
        }
    }

    /** A successful login resets the consecutive-failure count. */
    void clear(String emailKey) {
        try {
            redis.delete(failuresKey(emailKey));
        } catch (DataAccessException e) {
            degraded(e);
        }
    }

    /** A password reset proves ownership: drop both the failure count and any lock. */
    void unlock(String emailKey) {
        try {
            redis.delete(List.of(failuresKey(emailKey), lockKey(emailKey)));
        } catch (DataAccessException e) {
            degraded(e);
        }
    }

    private static String failuresKey(String emailKey) {
        return "login:fail:" + RedisRateLimiter.hash(emailKey);
    }

    private static String lockKey(String emailKey) {
        return "login:lock:" + RedisRateLimiter.hash(emailKey);
    }

    private static void degraded(DataAccessException e) {
        log.warn("redis_degraded feature=login_lockout ({})", e.getClass().getSimpleName());
    }
}
