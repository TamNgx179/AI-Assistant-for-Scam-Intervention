package com.scamintervention.platform.common.messaging;

import java.util.Map;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The broker topology, declared with exactly the arguments of deploy/rabbitmq/definitions.json.
 * The broker loads that file at boot; declaring it here too means a broker that did not load it
 * (Testcontainers, a fresh volume) still works. Declaring an existing object with the same
 * arguments is a no-op; different arguments would fail, which is why they must match the file.
 */
@Configuration(proxyBeanMethods = false)
public class RabbitTopology {

    public static final String EVENTS_EXCHANGE = "transfer.events";
    public static final String EVENTS_DLX = "transfer.events.dlx";
    public static final String NOTIFICATIONS_DLX = "notifications.dlx";
    public static final String READ_MODEL_QUEUE = "worker.read-model";
    public static final String READ_MODEL_DLQ = "worker.read-model.dlq";
    public static final String NOTIFICATIONS_QUEUE = "worker.notifications";
    public static final String NOTIFICATIONS_DLQ = "worker.notifications.dlq";
    /** Routing key prefix of notification requests; the queue binds {@code notification.*}. */
    public static final String NOTIFICATION_ROUTING_PREFIX = "notification.";

    @Bean
    Declarables brokerTopology() {
        TopicExchange events = new TopicExchange(EVENTS_EXCHANGE, true, false);
        FanoutExchange eventsDlx = new FanoutExchange(EVENTS_DLX, true, false);
        FanoutExchange notificationsDlx = new FanoutExchange(NOTIFICATIONS_DLX, true, false);

        Queue readModel = new Queue(READ_MODEL_QUEUE, true, false, false,
                Map.of("x-queue-type", "classic", "x-dead-letter-exchange", EVENTS_DLX));
        Queue readModelDlq = new Queue(READ_MODEL_DLQ, true, false, false, Map.of("x-queue-type", "classic"));
        Queue notifications = new Queue(NOTIFICATIONS_QUEUE, true, false, false,
                Map.of("x-queue-type", "classic", "x-dead-letter-exchange", NOTIFICATIONS_DLX));
        Queue notificationsDlq = new Queue(NOTIFICATIONS_DLQ, true, false, false, Map.of("x-queue-type", "classic"));

        Binding transfers = BindingBuilder.bind(readModel).to(events).with("transfer.*");
        Binding interventions = BindingBuilder.bind(readModel).to(events).with("intervention.*");
        Binding notificationRequests = BindingBuilder.bind(notifications).to(events).with(NOTIFICATION_ROUTING_PREFIX + "*");
        Binding readModelDead = BindingBuilder.bind(readModelDlq).to(eventsDlx);
        Binding notificationsDead = BindingBuilder.bind(notificationsDlq).to(notificationsDlx);

        return new Declarables(events, eventsDlx, notificationsDlx, readModel, readModelDlq, notifications,
                notificationsDlq, transfers, interventions, notificationRequests, readModelDead, notificationsDead);
    }
}
