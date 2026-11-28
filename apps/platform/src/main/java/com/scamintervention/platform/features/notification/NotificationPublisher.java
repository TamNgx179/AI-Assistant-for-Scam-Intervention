package com.scamintervention.platform.features.notification;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.scamintervention.platform.common.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Asks the worker to push a notification by writing an outbox row in the caller's transaction
 * (P11). The row exists only if that transaction commits, and the outbox publisher keeps retrying
 * until the broker has it, so a broker outage delays a notice instead of losing it. The event id
 * travels as the AMQP {@code message_id}; the worker deduplicates on it.
 */
@Component
@Profile("api")
public class NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);
    static final int SCHEMA_VERSION = 1;

    private final OutboxWriter outbox;

    NotificationPublisher(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** Must run inside a transaction (the outbox row commits with the change it announces). */
    public void publish(UUID userId, NotificationType type) {
        publish(userId, type, Map.of());
    }

    public void publish(UUID userId, NotificationType type, Map<String, String> params) {
        NotificationMessage message = new NotificationMessage(UUID.randomUUID(), userId, type.name(), Map.copyOf(params),
                Instant.now());
        outbox.append(message.eventId(), type.name(), type.routingKey(), message, SCHEMA_VERSION);
        log.info("notification_queued event={} user={} type={}", message.eventId(), userId, type);
    }
}
