package com.scamintervention.platform.features.notification;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.notification.PushSender.Push;
import com.scamintervention.platform.features.notification.PushSender.PushResult;
import com.scamintervention.platform.features.notification.schema.DeviceTokenEntity;
import com.scamintervention.platform.features.notification.schema.DeviceTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Worker side of a notification request: renders it and pushes it to every device of the user.
 * Dead tokens are deleted; temporary failures are retried with backoff and, when they persist,
 * the message is dead-lettered to {@code worker.notifications.dlq} (never requeued forever).
 * A Redis {@code SET NX} on the event id keeps a redelivered message from notifying twice.
 */
@Component
@Profile("worker")
class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);
    static final String DEDUP_PREFIX = "notif:";

    private final DeviceTokenRepository devices;
    private final PushSender sender;
    private final StringRedisTemplate redis;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final FeatureFlags features;
    private final AppProperties.Push config;

    NotificationListener(DeviceTokenRepository devices, PushSender sender, StringRedisTemplate redis,
            TransactionTemplate transaction, JsonMapper json, FeatureFlags features, AppProperties properties) {
        this.features = features;
        this.devices = devices;
        this.sender = sender;
        this.redis = redis;
        this.transaction = transaction;
        this.json = json;
        this.config = properties.push();
    }

    @RabbitListener(queues = RabbitTopology.NOTIFICATIONS_QUEUE)
    void onMessage(Message message) {
        NotificationMessage request = parse(message);
        NotificationType type = NotificationType.parse(request.type())
                .orElseThrow(() -> reject("unknown_type", request.eventId() + " type=" + request.type()));
        if (!features.isEnabled(Feature.PUSH_NOTIFICATIONS)) {
            // Switched off by an admin: acknowledge and drop. Nothing is queued to be sent later.
            log.info("push_skipped reason=feature_disabled event={} type={}", request.eventId(), type);
            return;
        }
        List<DeviceTokenEntity> targets = devices.findByUserIdOrderByLastSeenAtAscIdAsc(request.userId());
        if (targets.isEmpty()) {
            log.info("push_skipped reason=no_devices event={} user={} type={}", request.eventId(), request.userId(), type);
            return;
        }
        String dedupKey = DEDUP_PREFIX + request.eventId();
        if (!claim(dedupKey)) {
            log.info("push_skipped reason=duplicate event={} type={}", request.eventId(), type);
            return;
        }
        Outcome outcome = deliver(Push.of(type, request.eventId(), request.params()), targets);
        log.info("push_done event={} user={} type={} sent={} removed={} failed={} configError={}", request.eventId(),
                request.userId(), type, outcome.sent, outcome.removed, outcome.pending.size(), outcome.configError);
        if (outcome.configError || !outcome.pending.isEmpty()) {
            release(dedupKey);
            throw new AmqpRejectAndDontRequeueException("push not delivered: event=" + request.eventId()
                    + (outcome.configError ? " reason=config_error" : " reason=retries_exhausted"));
        }
    }

    private Outcome deliver(Push push, List<DeviceTokenEntity> targets) {
        Outcome outcome = new Outcome();
        List<DeviceTokenEntity> pending = new ArrayList<>(targets);
        Duration backoff = config.retryInitialDelay();
        for (int attempt = 0; ; attempt++) {
            List<DeviceTokenEntity> retry = new ArrayList<>();
            Duration serverWait = Duration.ZERO;
            for (DeviceTokenEntity device : pending) {
                PushResult result = sender.send(device.getToken(), push);
                switch (result) {
                    case PushResult.Sent sent -> outcome.sent++;
                    case PushResult.InvalidToken invalid -> {
                        removeDead(device, invalid.reason());
                        outcome.removed++;
                    }
                    case PushResult.ConfigError error -> {
                        log.error("push_config_error event={} reason={} token=…{}", push.eventId(), error.reason(),
                                PushTokens.suffix(device.getToken()));
                        outcome.configError = true;
                    }
                    case PushResult.Retryable retryable -> {
                        log.warn("push_retryable event={} attempt={} reason={} token=…{}", push.eventId(), attempt + 1,
                                retryable.reason(), PushTokens.suffix(device.getToken()));
                        retry.add(device);
                        if (retryable.retryAfter() != null && retryable.retryAfter().compareTo(serverWait) > 0) {
                            serverWait = retryable.retryAfter();
                        }
                    }
                }
            }
            pending = retry;
            if (pending.isEmpty() || attempt >= config.maxRetries()) {
                outcome.pending = pending;
                return outcome;
            }
            Duration wait = serverWait.compareTo(backoff) > 0 ? serverWait : backoff;
            if (wait.compareTo(config.maxRetryAfter()) > 0) {
                wait = config.maxRetryAfter();
            }
            if (!sleep(wait)) {
                outcome.pending = pending;
                return outcome;
            }
            backoff = backoff.multipliedBy(2);
        }
    }

    private void removeDead(DeviceTokenEntity device, String reason) {
        Integer deleted = transaction.execute(status -> devices.deleteDead(device.getToken(), device.getLastSeenAt()));
        log.info("device_token_removed reason={} user={} token=…{} deleted={}", reason, device.getUserId(),
                PushTokens.suffix(device.getToken()), deleted);
    }

    private NotificationMessage parse(Message message) {
        try {
            NotificationMessage request = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8),
                    NotificationMessage.class);
            if (request == null || request.eventId() == null || request.userId() == null) {
                throw reject("malformed", "missing eventId or userId");
            }
            return request;
        } catch (JacksonException e) {
            throw reject("malformed", e.getClass().getSimpleName());
        }
    }

    private static AmqpRejectAndDontRequeueException reject(String reason, String detail) {
        log.error("notification_rejected reason={} {}", reason, detail);
        return new AmqpRejectAndDontRequeueException("notification rejected: " + reason);
    }

    /** True when this delivery owns the event. Redis down: send anyway (a rare duplicate beats a lost notice). */
    private boolean claim(String key) {
        try {
            return !Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(key, "1", config.dedupTtl()));
        } catch (DataAccessException e) {
            log.warn("redis_degraded feature=push_dedup ({})", e.getClass().getSimpleName());
            return true;
        }
    }

    /** A dead-lettered event may be replayed from the DLQ later; it must not count as sent. */
    private void release(String key) {
        try {
            redis.delete(key);
        } catch (DataAccessException e) {
            log.warn("redis_degraded feature=push_dedup ({})", e.getClass().getSimpleName());
        }
    }

    private static boolean sleep(Duration wait) {
        try {
            Thread.sleep(wait);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static final class Outcome {
        int sent;
        int removed;
        boolean configError;
        List<DeviceTokenEntity> pending = List.of();
    }
}
