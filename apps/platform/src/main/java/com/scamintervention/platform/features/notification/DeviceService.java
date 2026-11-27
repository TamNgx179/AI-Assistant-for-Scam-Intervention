package com.scamintervention.platform.features.notification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.notification.schema.DeviceTokenEntity;
import com.scamintervention.platform.features.notification.schema.DeviceTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The devices that receive a user's pushes. A token belongs to whoever registered it last, so an
 * install that signs in to another account stops getting the old account's notices. At most
 * {@code app.push.max-devices-per-user} per user; the least recently seen goes first.
 */
@Service
@Profile("api")
public class DeviceService {

    private static final Logger log = LoggerFactory.getLogger(DeviceService.class);

    private final DeviceTokenRepository devices;
    private final NotificationPublisher publisher;
    private final RedisRateLimiter rateLimiter;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AppProperties.Push config;
    private final AppProperties.RateLimit limits;

    DeviceService(DeviceTokenRepository devices, NotificationPublisher publisher, RedisRateLimiter rateLimiter,
            JdbcTemplate jdbc, TransactionTemplate transaction, AppProperties properties) {
        this.devices = devices;
        this.publisher = publisher;
        this.rateLimiter = rateLimiter;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.config = properties.push();
        this.limits = properties.auth().rateLimit();
    }

    void register(UUID userId, String token, String platform) {
        try {
            upsert(userId, token, platform);
        } catch (DataIntegrityViolationException concurrentInsert) {
            // The same token was inserted by a parallel request; the second pass updates that row.
            upsert(userId, token, platform);
        }
        log.info("device_registered user={} platform={} token=…{}", userId, platform, PushTokens.suffix(token));
    }

    private void upsert(UUID userId, String token, String platform) {
        transaction.executeWithoutResult(status -> {
            lockUser(userId);
            Instant now = Instant.now();
            devices.findByToken(token).ifPresentOrElse(existing -> {
                if (!existing.getUserId().equals(userId)) {
                    log.info("device_reassigned from={} to={} token=…{}", existing.getUserId(), userId, PushTokens.suffix(token));
                }
                existing.refresh(userId, platform, now);
                devices.saveAndFlush(existing);
            }, () -> devices.saveAndFlush(new DeviceTokenEntity(userId, token, platform, now)));
            List<DeviceTokenEntity> owned = devices.findByUserIdOrderByLastSeenAtAscIdAsc(userId);
            int excess = owned.size() - config.maxDevicesPerUser();
            for (int i = 0; i < excess; i++) {
                devices.delete(owned.get(i));
                log.info("device_evicted user={} token=…{}", userId, PushTokens.suffix(owned.get(i).getToken()));
            }
        });
    }

    /** Removes {@code token} if it is the caller's; anything else is silently ignored. */
    void unregister(UUID userId, String token) {
        Integer deleted = transaction.execute(status -> devices.deleteOwned(token, userId));
        if (deleted != null && deleted > 0) {
            log.info("device_unregistered user={} token=…{}", userId, PushTokens.suffix(token));
        }
    }

    void sendTest(UUID userId) {
        rateLimiter.hit("device-test-user", userId.toString(), config.testPerUser(), limits.window()).ifPresent(wait -> {
            log.info("rate_limited bucket=device-test-user");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        // The outbox row needs a transaction; it is sent to the worker by the outbox publisher.
        transaction.executeWithoutResult(status -> publisher.publish(userId, NotificationType.TEST));
    }

    /**
     * Forgets every device of {@code userId}; used when an account is taken back from whoever held
     * it, so their phone stops receiving the owner's notices. Joins the caller's transaction.
     */
    public int removeAllForUser(UUID userId) {
        return devices.deleteAllOwnedBy(userId);
    }

    private void lockUser(UUID userId) {
        long key = userId.getMostSignificantBits() ^ userId.getLeastSignificantBits() ^ 0x5DEECE66DL;
        jdbc.query("select pg_advisory_xact_lock(?)", resultSet -> null, key);
    }
}
