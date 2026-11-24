package com.scamintervention.platform.features.notification;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.scamintervention.platform.common.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the worker to push a notification. Inside a transaction the message leaves only after the
 * commit, so a rolled-back change never notifies. A broker failure is logged as
 * {@code notification_publish_failed} and never fails the caller's request: that notification is
 * lost (security and test notices only; transfer notices will go through the outbox).
 */
@Component
@Profile("api")
public class NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);

    private final RabbitTemplate rabbit;
    private final JsonMapper json;

    NotificationPublisher(RabbitTemplate rabbit, JsonMapper json) {
        this.rabbit = rabbit;
        this.json = json;
    }

    public void publish(UUID userId, NotificationType type) {
        publish(userId, type, Map.of());
    }

    public void publish(UUID userId, NotificationType type, Map<String, String> params) {
        NotificationMessage message = new NotificationMessage(UUID.randomUUID(), userId, type.name(), Map.copyOf(params),
                Instant.now());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(message, type);
                }
            });
        } else {
            send(message, type);
        }
    }

    private void send(NotificationMessage message, NotificationType type) {
        try {
            Message amqp = MessageBuilder.withBody(json.writeValueAsString(message).getBytes(StandardCharsets.UTF_8))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setContentEncoding(StandardCharsets.UTF_8.name())
                    .setMessageId(message.eventId().toString())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setHeader("type", type.name())
                    .setHeader("schemaVersion", 1)
                    .build();
            rabbit.send(RabbitTopology.EVENTS_EXCHANGE, type.routingKey(), amqp);
            log.info("notification_published event={} user={} type={}", message.eventId(), message.userId(), type);
        } catch (AmqpException | tools.jackson.core.JacksonException e) {
            log.error("notification_publish_failed event={} user={} type={} ({})", message.eventId(), message.userId(), type,
                    e.getClass().getSimpleName());
        }
    }
}
