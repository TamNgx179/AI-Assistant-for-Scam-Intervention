package com.scamintervention.platform.features.transfer;

import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * The two Redis shortcuts of the create path. Neither is a source of truth: the idempotency key's
 * real guard is the unique index, and the baseline is recomputed from PostgreSQL when Redis is
 * unusable. A Redis failure is reported (so the caller can skip the AI, rule 16) but never thrown.
 */
@Component
@Profile("api")
class TransferCaches {

    private static final Logger log = LoggerFactory.getLogger(TransferCaches.class);

    /** Result of claiming an idempotency key in Redis. */
    enum Claim {
        /** First request with this key. */
        FIRST,
        /** Another request with this key came first (it may still be running). */
        SEEN,
        /** Redis could not be used. */
        REDIS_DOWN
    }

    private final StringRedisTemplate redis;
    private final TransferRepository transfers;
    private final AppProperties.Transfer config;

    TransferCaches(StringRedisTemplate redis, TransferRepository transfers, AppProperties properties) {
        this.redis = redis;
        this.transfers = transfers;
        this.config = properties.transfer();
    }

    Claim claim(UUID userId, UUID key) {
        try {
            Boolean first = redis.opsForValue().setIfAbsent("idem:" + userId + ":" + key, "1", config.idempotencyTtl());
            return Boolean.TRUE.equals(first) ? Claim.FIRST : Claim.SEEN;
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=idempotency error={}", e.getClass().getSimpleName());
            return Claim.REDIS_DOWN;
        }
    }

    /** Forgets a claim whose request created nothing (validation failed later), so a retry is not blocked. */
    void release(UUID userId, UUID key) {
        try {
            redis.delete("idem:" + userId + ":" + key);
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=idempotency error={}", e.getClass().getSimpleName());
        }
    }

    /** Drops the cached baseline after a release, so the next transfer sees the new history. */
    void forgetBaseline(UUID userId) {
        try {
            redis.delete("baseline:" + userId);
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=baseline error={}", e.getClass().getSimpleName());
        }
    }

    /** Median of the last released amounts, or empty when the sender has none yet. */
    Optional<Double> baseline(UUID userId) {
        String cacheKey = "baseline:" + userId;
        try {
            String cached = redis.opsForValue().get(cacheKey);
            if (cached != null) {
                return cached.isEmpty() ? Optional.empty() : Optional.of(Double.valueOf(cached));
            }
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=baseline error={}", e.getClass().getSimpleName());
            return Optional.ofNullable(transfers.medianOfRecentReleased(userId, config.baselineSize()));
        }
        Double median = transfers.medianOfRecentReleased(userId, config.baselineSize());
        try {
            redis.opsForValue().set(cacheKey, median == null ? "" : median.toString(), config.baselineTtl());
        } catch (RuntimeException e) {
            log.warn("redis_degraded feature=baseline error={}", e.getClass().getSimpleName());
        }
        return Optional.ofNullable(median);
    }
}
