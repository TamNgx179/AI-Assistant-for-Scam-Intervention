package com.scamintervention.platform.it;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import com.jayway.jsonpath.JsonPath;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Reads what the api published to {@code worker.notifications}. Api ITs run no worker, so the
 * queue keeps every request; messages for other users are skipped.
 */
final class NotificationQueue {

    static final String QUEUE = "worker.notifications";

    private NotificationQueue() {
    }

    /** The first request for {@code userId}, waiting up to 5 s. */
    static Message await(RabbitTemplate rabbit, String userId, String type) {
        return find(rabbit, userId, type, Duration.ofSeconds(5))
                .orElseThrow(() -> new AssertionError("no " + type + " notification for " + userId));
    }

    static Optional<Message> find(RabbitTemplate rabbit, String userId, String type, Duration within) {
        long deadline = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < deadline) {
            Message message = rabbit.receive(QUEUE, 200);
            if (message == null) {
                continue;
            }
            String body = body(message);
            if (userId.equals(JsonPath.read(body, "$.userId")) && type.equals(JsonPath.read(body, "$.type"))) {
                return Optional.of(message);
            }
        }
        return Optional.empty();
    }

    static String body(Message message) {
        return new String(message.getBody(), StandardCharsets.UTF_8);
    }
}
