package com.scamintervention.platform.common.outbox;

import java.time.Clock;
import java.util.UUID;

import com.scamintervention.platform.common.web.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records an event in the outbox inside the caller's transaction, so it exists exactly when the
 * change it announces was committed. Calling it without a transaction is a programming error.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository events;
    private final JsonMapper json;
    private final Clock clock;

    @Autowired
    OutboxWriter(OutboxRepository events, JsonMapper json) {
        this(events, json, Clock.systemUTC());
    }

    OutboxWriter(OutboxRepository events, JsonMapper json, Clock clock) {
        this.events = events;
        this.json = json;
        this.clock = clock;
    }

    /**
     * @param eventId       becomes the AMQP {@code message_id}; consumers deduplicate on it
     * @param type          stable event type, sent as the {@code type} header
     * @param routingKey    routing key on the {@code transfer.events} exchange
     * @param payload       serialised to JSON as the message body
     * @param schemaVersion sent as the {@code schemaVersion} header
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID eventId, String type, String routingKey, Object payload, int schemaVersion) {
        String body = json.writeValueAsString(payload);
        events.save(new OutboxEventEntity(eventId, type, routingKey, body, schemaVersion,
                MDC.get(CorrelationIdFilter.MDC_KEY), clock.instant()));
    }
}
