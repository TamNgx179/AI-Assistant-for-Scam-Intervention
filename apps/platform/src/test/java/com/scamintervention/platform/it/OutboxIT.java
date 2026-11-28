package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.common.outbox.OutboxPublisher;
import com.scamintervention.platform.common.outbox.OutboxWriter;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P11 over real PostgreSQL and RabbitMQ: an event written with the change goes out with confirms
 * and headers; rollback writes nothing; an unroutable message is never marked sent and backs off;
 * concurrent publishers send every row exactly once.
 */
@ApiIntegrationTest
class OutboxIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    OutboxWriter writer;

    @Autowired
    OutboxPublisher publisher;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    AmqpAdmin admin;

    // ---- AC-1 ----

    @Test
    void aPasswordChangeNoticeIsSentWithItsHeadersAfterTheBrokerConfirms() {
        String access = register();
        String requestId = "p11-" + UUID.randomUUID().toString().substring(0, 8);

        HttpResponse<String> changed = Http.send(Http.authedPostJson(port, access, "/v1/me/password",
                "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"matkhauMoi2026\"}").header("X-Request-Id", requestId));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);

        String eventId = jdbc.queryForObject(
                "select event_id::text from outbox_event where correlation_id = ? and type = 'SECURITY_PASSWORD_CHANGED'",
                String.class, requestId);
        awaitTrue(() -> "SENT".equals(status(eventId)), Duration.ofSeconds(15), "row SENT");
        assertThat(jdbc.queryForObject("select sent_at is not null from outbox_event where event_id = ?::uuid",
                Boolean.class, eventId)).isTrue();

        Message message = receive(RabbitTopology.NOTIFICATIONS_QUEUE, eventId, Duration.ofSeconds(10));
        assertThat(message).as("delivered to worker.notifications").isNotNull();
        assertThat(message.getMessageProperties().getHeaders())
                .containsEntry("type", "SECURITY_PASSWORD_CHANGED")
                .containsEntry("schemaVersion", 1)
                .containsEntry("correlationId", requestId);
        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("notification.security_password_changed");
        assertThat(new String(message.getBody())).contains("\"eventId\"").contains(eventId);
    }

    // ---- AC-5 / EC-6 / EC-7 ----

    @Test
    void aRolledBackChangeWritesNoEventAndWritingOutsideATransactionFails() {
        UUID rolledBack = UUID.randomUUID();
        transaction.executeWithoutResult(status -> {
            writer.append(rolledBack, "TEST", "notification.test", Map.of("k", "v"), 1);
            status.setRollbackOnly();
        });

        assertThat(count(rolledBack)).isZero();
        assertThatThrownBy(() -> writer.append(UUID.randomUUID(), "TEST", "notification.test", Map.of(), 1))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    // ---- AC-3 / EC-4 / EC-9 ----

    @Test
    void anUnroutableMessageIsNeverMarkedSentAndBacksOff() {
        UUID eventId = UUID.randomUUID();
        transaction.executeWithoutResult(status ->
                writer.append(eventId, "NOWHERE", "nowhere.p11", Map.of("k", "v"), 1));
        try {
            awaitTrue(() -> attempts(eventId) >= 2, Duration.ofSeconds(20), "two failed attempts");

            Map<String, Object> row = jdbc.queryForMap(
                    "select status, attempts, last_error, next_attempt_at from outbox_event where event_id = ?", eventId);
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat((String) row.get("last_error")).startsWith("returned");
            Instant next = ((java.sql.Timestamp) row.get("next_attempt_at")).toInstant();
            assertThat(next).isAfter(Instant.now().minusSeconds(1)).isBefore(Instant.now().plusSeconds(61));
        } finally {
            jdbc.update("delete from outbox_event where event_id = ?", eventId);
        }
    }

    // ---- AC-4 / EC-5 / EC-8 ----

    @Test
    void twoPublishersRacingOverTwoHundredRowsSendEachOneExactlyOnce() throws Exception {
        String routing = "outboxtest." + UUID.randomUUID().toString().substring(0, 8);
        // Not auto-delete: a timed receive uses a consumer, and cancelling it would delete the queue.
        Queue queue = new Queue("test." + routing, false, false, false);
        admin.declareQueue(queue);
        Binding binding = BindingBuilder.bind(queue).to(new TopicExchange(RabbitTopology.EVENTS_EXCHANGE)).with(routing);
        admin.declareBinding(binding);
        List<UUID> ids = new ArrayList<>();
        transaction.executeWithoutResult(status -> {
            for (int i = 0; i < 200; i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                writer.append(id, "TEST", routing, Map.of("i", i), 1);
            }
        });

        // The scheduled publisher runs as well, so up to three publishers compete for the rows.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<?>> runs = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            runs.add(pool.submit(() -> {
                while (publisher.publishBatch() > 0) {
                    // keep going until nothing is due
                }
            }));
        }
        for (Future<?> run : runs) {
            run.get();
        }
        pool.shutdown();
        awaitTrue(() -> sentCount(ids) == 200, Duration.ofSeconds(20), "all 200 SENT");

        Set<String> received = new HashSet<>();
        int total = 0;
        Message message;
        while ((message = rabbit.receive(queue.getName(), 2000)) != null) {
            received.add(message.getMessageProperties().getMessageId());
            total++;
        }
        assertThat(total).as("no duplicates").isEqualTo(200);
        assertThat(received).hasSize(200).containsExactlyInAnyOrderElementsOf(ids.stream().map(UUID::toString).toList());
        admin.removeBinding(binding);
        admin.deleteQueue(queue.getName());
    }

    // ---- helpers ----

    private String register() {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\""
                + AuthFlowIT.newEmail() + "\",\"password\":\"" + PASSWORD + "\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.accessToken");
    }

    private String status(String eventId) {
        return jdbc.queryForObject("select status from outbox_event where event_id = ?::uuid", String.class, eventId);
    }

    private int count(UUID eventId) {
        return jdbc.queryForObject("select count(*) from outbox_event where event_id = ?", Integer.class, eventId);
    }

    private int attempts(UUID eventId) {
        return jdbc.queryForObject("select attempts from outbox_event where event_id = ?", Integer.class, eventId);
    }

    private int sentCount(List<UUID> ids) {
        return jdbc.queryForObject("select count(*) from outbox_event where status = 'SENT' and event_id = any(?)",
                Integer.class, (Object) ids.toArray(new UUID[0]));
    }

    /** Reads the queue until the message with {@code messageId} arrives; other messages are discarded. */
    private Message receive(String queue, String messageId, Duration within) {
        long end = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < end) {
            Message message = rabbit.receive(queue, 500);
            if (message != null && messageId.equals(message.getMessageProperties().getMessageId())) {
                return message;
            }
        }
        return null;
    }

    static void awaitTrue(java.util.function.BooleanSupplier condition, Duration within, String what) {
        long end = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(what, e);
            }
        }
        throw new AssertionError("timed out waiting for: " + what);
    }
}
