package com.scamintervention.platform.worker.projector;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import com.rabbitmq.client.Channel;
import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.config.WorkerProperties;
import com.scamintervention.platform.features.review.ReviewProjection;
import com.scamintervention.platform.worker.WorkerShutdown;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Explicit ack is outside the transaction. No body or private snapshot is written to logs. */
@Component
@Profile("worker")
public class ReadModelListener {
    private static final Logger log = LoggerFactory.getLogger(ReadModelListener.class);
    private static final Set<String> TYPES = Set.of("transfer.held","transfer.released","transfer.cancelled","intervention.closed");
    private final ReviewProjection projection;
    private final JsonMapper json;
    private final Duration retryDelay;
    private final WorkerShutdown shutdown;
    public ReadModelListener(ReviewProjection projection, JsonMapper json, WorkerProperties properties, WorkerShutdown shutdown) {
        this.projection=projection;
        this.json=json;
        this.retryDelay=properties.retryDelay();
        this.shutdown=shutdown;
    }
    record Event(UUID id, UUID transferId, Long version, Instant time) { }

    @RabbitListener(queues=RabbitTopology.READ_MODEL_QUEUE, containerFactory="readModelListenerFactory")
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        Event event;
        try { event=parse(message); }
        catch (RuntimeException e) {
            log.warn("read_model_rejected reason=invalid_envelope");
            channel.basicReject(tag,false);
            return;
        }
        for (int attempt=0; ; attempt++) {
            if (shutdown.stopping() || Thread.currentThread().isInterrupted()) return; // Channel close redelivers unacked work.
            try {
                projection.apply(event.id(),event.transferId(),event.version(),event.time());
                break;
            } catch (RuntimeException e) {
                if (!retryable(e) || attempt >= 3) {
                    log.warn("read_model_rejected reason={} event={} error={}",
                            retryable(e) ? "retries_exhausted" : "processing_error",event.id(),e.getClass().getSimpleName());
                    channel.basicReject(tag,false);
                    return;
                }
                try { Thread.sleep(retryDelay.multipliedBy(1L << attempt)); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            }
        }
        channel.basicAck(tag,false); // A lost ack safely redelivers an already claimed event.
    }

    Event parse(Message message) {
        var headers=message.getMessageProperties();
        UUID messageId=UUID.fromString(headers.getMessageId());
        Object schema=headers.getHeaders().get("schemaVersion");
        Object headerType=headers.getHeaders().get("type");
        if (!(schema instanceof Integer || schema instanceof Long) || ((Number)schema).longValue()!=1
                || !(headerType instanceof String type)
                || !TYPES.contains(type) || !type.equals(headers.getReceivedRoutingKey())) throw invalid();
        JsonNode body=json.readTree(message.getBody());
        if (body==null || !body.isObject()) throw invalid();
        UUID transferId=UUID.fromString(requiredText(body,"transferId"));
        boolean legacy="intervention.closed".equals(type) && !body.has("eventId");
        if (legacy) {
            if (body.has("schemaVersion") || body.has("type") || body.has("transferVersion")
                    || !body.hasNonNull("mode") || !body.hasNonNull("closeReason")
                    || !Set.of("AI","SCRIPTED").contains(requiredText(body,"mode"))) throw invalid();
            // P14 stores no occurredAt. Source closed_at is authoritative for metadata, and the
            // broker timestamp if present is only an observed-event watermark.
            Instant time=headers.getTimestamp()==null ? Instant.now() : headers.getTimestamp().toInstant();
            return new Event(messageId,transferId,null,time);
        }
        if (!messageId.equals(UUID.fromString(requiredText(body,"eventId")))
                || !type.equals(requiredText(body,"type")) || !body.path("schemaVersion").isIntegralNumber()
                || body.path("schemaVersion").intValue()!=1
                || !body.path("transferVersion").isIntegralNumber() || !body.path("transferVersion").canConvertToLong()
                || body.path("transferVersion").longValue()<0 || !body.path("payload").isObject()) throw invalid();
        var payload=body.path("payload");
        String status=requiredText(payload,"status");
        if (("transfer.held".equals(type) && !"HELD".equals(status))
                || ("transfer.released".equals(type) && !"RELEASED".equals(status))
                || ("intervention.closed".equals(type) && !"CLOSED".equals(status))
                || ("transfer.cancelled".equals(type) && !Set.of("CANCELLED","EXPIRED").contains(status))) throw invalid();
        if (type.startsWith("transfer.")) {
            for (String key : new String[]{"lane","amountMinor","createdAt"}) if (!payload.hasNonNull(key)) throw invalid();
            if (!Set.of("GREEN","GREY","RED").contains(requiredText(payload,"lane"))
                    || !payload.path("amountMinor").isIntegralNumber() || !payload.path("amountMinor").canConvertToLong()
                    || payload.path("amountMinor").longValue()<=0) throw invalid();
            Instant.parse(requiredText(payload,"createdAt"));
            if ("EXPIRED".equals(status) && !"EXPIRED".equals(requiredText(payload,"reason"))) throw invalid();
        }
        return new Event(messageId,transferId,body.path("transferVersion").longValue(),
                Instant.parse(requiredText(body,"occurredAt")));
    }

    private static String requiredText(JsonNode node,String key) {
        if (!node.path(key).isString() || node.path(key).stringValue().isBlank()) throw invalid();
        return node.path(key).stringValue();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid event envelope"); }

    private static boolean retryable(Throwable error) {
        if (error instanceof TransientDataAccessException || error instanceof TransactionException
                || error instanceof org.springframework.dao.DataAccessResourceFailureException) return true;
        for (Throwable cause=error;cause!=null;cause=cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql) {
                String state=sql.getSQLState();
                if (state!=null && (state.startsWith("08") || Set.of("55P03","57014","40001","40P01").contains(state))) return true;
            }
        }
        return false;
    }
}
