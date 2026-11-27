package com.scamintervention.platform.common.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.config.AppProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.connection.ConnectionUnblockedEvent;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends outbox rows to RabbitMQ (api process only). Each round locks up to {@code batchSize} due
 * rows with {@code FOR UPDATE SKIP LOCKED}, sends them with a correlated publisher confirm and
 * {@code mandatory}, and marks a row SENT only after an ack for a message that was not returned.
 * Anything else (nack, return, timeout, connection error) pushes the row back with exponential
 * backoff; a row is never dropped. Delivery is at least once: consumers deduplicate on
 * {@code message_id}.
 */
@Component
@Profile("api")
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    /** Rounds per scheduled run, so a backlog drains quickly without one run never ending. */
    private static final int MAX_ROUNDS_PER_RUN = 20;

    private final OutboxRepository events;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transaction;
    private final AppProperties.Outbox config;
    private final Clock clock;
    private final Counter sent;
    private final Counter failed;
    private volatile boolean brokerBlocked;
    private volatile boolean failing;

    @Autowired
    OutboxPublisher(OutboxRepository events, RabbitTemplate rabbit, TransactionTemplate transaction,
            AppProperties properties, MeterRegistry meters) {
        this(events, rabbit, transaction, properties.outbox(), meters, Clock.systemUTC());
    }

    OutboxPublisher(OutboxRepository events, RabbitTemplate rabbit, TransactionTemplate transaction,
            AppProperties.Outbox config, MeterRegistry meters, Clock clock) {
        this.events = events;
        this.rabbit = rabbit;
        this.transaction = transaction;
        this.config = config;
        this.clock = clock;
        this.sent = Counter.builder("outbox_publish_total").tag("result", "sent")
                .description("Outbox events acknowledged by the broker").register(meters);
        this.failed = Counter.builder("outbox_publish_total").tag("result", "failed")
                .description("Outbox publish attempts that failed and were rescheduled").register(meters);
        Gauge.builder("outbox_pending_events", this, OutboxPublisher::pendingOrNaN)
                .description("Outbox events not yet acknowledged by the broker").register(meters);
        Gauge.builder("outbox_oldest_pending_age_seconds", this, OutboxPublisher::oldestAgeOrNaN)
                .description("Age of the oldest unsent outbox event (0 when none)").register(meters);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval}", initialDelayString = "${app.outbox.poll-interval}")
    public void poll() {
        if (!config.enabled()) {
            return;
        }
        if (brokerBlocked) {
            // The broker is refusing publishes (memory / disk alarm); sending would block this
            // thread while holding row locks. Rows stay PENDING and go out once it is unblocked.
            return;
        }
        for (int round = 0; round < MAX_ROUNDS_PER_RUN; round++) {
            if (publishBatch() < config.batchSize()) {
                return;
            }
        }
    }

    /** One round: returns how many rows were due (so the caller knows whether more are waiting). */
    public int publishBatch() {
        Integer handled = transaction.execute(status -> {
            List<OutboxEventEntity> due = events.lockDue(clock.instant(), config.batchSize());
            if (due.isEmpty()) {
                return 0;
            }
            List<CorrelationData> confirms = new ArrayList<>(due.size());
            String sendError = null;
            for (OutboxEventEntity row : due) {
                if (sendError != null) {
                    confirms.add(null);
                    continue;
                }
                CorrelationData correlation = new CorrelationData(row.getEventId().toString());
                try {
                    rabbit.send(RabbitTopology.EVENTS_EXCHANGE, row.getRoutingKey(), toMessage(row), correlation);
                    confirms.add(correlation);
                } catch (AmqpException e) {
                    // The connection is gone; the remaining rows of this round would fail the same way.
                    sendError = "send_failed:" + e.getClass().getSimpleName();
                    confirms.add(null);
                }
            }
            Instant deadline = clock.instant().plus(config.confirmTimeout());
            int sentNow = 0;
            List<String> failures = new ArrayList<>();
            for (int i = 0; i < due.size(); i++) {
                OutboxEventEntity row = due.get(i);
                String reason = confirms.get(i) == null ? sendError : awaitConfirm(confirms.get(i), deadline);
                Instant now = clock.instant();
                if (reason == null) {
                    row.markSent(now);
                    sentNow++;
                } else {
                    row.markFailed(reason, now, config.initialBackoff(), config.maxBackoff());
                    failures.add(row.getId() + ":" + row.getType() + ":" + row.getAttempts() + ":" + reason);
                }
            }
            events.saveAll(due);
            record(sentNow, failures);
            return due.size();
        });
        return handled == null ? 0 : handled;
    }

    private String awaitConfirm(CorrelationData correlation, Instant deadline) {
        long waitMillis = Math.max(Duration.between(clock.instant(), deadline).toMillis(), 1);
        try {
            CorrelationData.Confirm confirm = correlation.getFuture().get(waitMillis, TimeUnit.MILLISECONDS);
            if (!confirm.ack()) {
                return "nack" + (confirm.reason() == null ? "" : ":" + confirm.reason());
            }
            if (correlation.getReturned() != null) {
                return "returned:" + correlation.getReturned().getReplyText();
            }
            return null;
        } catch (TimeoutException e) {
            return "confirm_timeout";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrupted";
        } catch (ExecutionException e) {
            return "confirm_failed:" + e.getCause().getClass().getSimpleName();
        }
    }

    private static Message toMessage(OutboxEventEntity row) {
        Message message = MessageBuilder.withBody(row.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(row.getEventId().toString())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setHeader("type", row.getType())
                .setHeader("schemaVersion", row.getSchemaVersion())
                .build();
        if (row.getCorrelationId() != null) {
            message.getMessageProperties().setHeader("correlationId", row.getCorrelationId());
        }
        return message;
    }

    private void record(int sentNow, List<String> failures) {
        sent.increment(sentNow);
        failed.increment(failures.size());
        if (!failures.isEmpty()) {
            failing = true;
            // id:type:attempts:reason only - never the payload.
            log.warn("outbox_publish_failed count={} rows={}", failures.size(), failures);
        } else if (failing && sentNow > 0) {
            failing = false;
            log.info("outbox_publish_recovered sent={}", sentNow);
        }
    }

    @EventListener
    void onBlocked(ConnectionBlockedEvent event) {
        brokerBlocked = true;
        log.warn("outbox_broker_blocked reason={}", event.getReason());
    }

    @EventListener
    void onUnblocked(ConnectionUnblockedEvent event) {
        brokerBlocked = false;
        log.info("outbox_broker_unblocked");
    }

    private double pendingOrNaN() {
        try {
            return events.countPending();
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    private double oldestAgeOrNaN() {
        try {
            return events.oldestPendingCreatedAt()
                    .map(created -> Math.max(Duration.between(created, clock.instant()).toMillis(), 0) / 1000.0)
                    .orElse(0.0);
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }
}
