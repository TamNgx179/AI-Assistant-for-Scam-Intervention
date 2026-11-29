package com.scamintervention.platform.features.transfer;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.scamintervention.platform.common.outbox.OutboxWriter;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import com.scamintervention.platform.features.transfer.schema.TransferEntity;
import org.springframework.stereotype.Component;

/**
 * Records, in the caller's transaction, what a status change announces: the read-model event
 * ({@code transfer.<status>}) and the push for whoever must act or be told. Payloads never carry an
 * account number or the note.
 */
@Component
class TransferEvents {

    static final int SCHEMA_VERSION = 1;

    private final OutboxWriter outbox;
    private final NotificationPublisher notifications;

    TransferEvents(OutboxWriter outbox, NotificationPublisher notifications) {
        this.outbox = outbox;
        this.notifications = notifications;
    }

    void decided(TransferEntity transfer, Instant now) {
        decided(transfer,now,"USER");
    }

    void decided(TransferEntity transfer, Instant now, String cancellationReason) {
        String type = transfer.getStatus() == Status.EXPIRED ? "transfer.cancelled"
                : "transfer." + transfer.getStatus().name().toLowerCase(Locale.ROOT);
        UUID eventId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", transfer.getStatus().name());
        payload.put("lane", transfer.getLane().name());
        payload.put("amountMinor", transfer.getAmountMinor());
        payload.put("riskLevel", transfer.getRiskLevel());
        payload.put("holdReason", transfer.getHoldReason() == null ? null : transfer.getHoldReason().name());
        payload.put("senderId", transfer.getUserId());
        payload.put("recipientId", transfer.getRecipientId());
        payload.put("createdAt", transfer.getCreatedAt());
        if (transfer.getStatus() == Status.CANCELLED) payload.put("reason", cancellationReason);
        if (transfer.getStatus() == Status.EXPIRED) payload.put("reason", "EXPIRED");
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("type", type);
        envelope.put("schemaVersion", SCHEMA_VERSION);
        envelope.put("transferId", transfer.getId());
        envelope.put("transferVersion", transfer.getVersion());
        envelope.put("occurredAt", now);
        envelope.put("payload", payload);
        outbox.append(eventId, type, type, envelope, SCHEMA_VERSION);

        // The transfer id lets a tap open the transfer; the app re-reads it with the user's own token.
        Map<String, String> link = Map.of("transferId", transfer.getId().toString());
        if (transfer.getStatus() == Status.RELEASED && transfer.getRecipientId() != null) {
            notifications.publish(transfer.getRecipientId(), NotificationType.TRANSFER_RECEIVED, link);
            if (transfer.getHoldReason() != null && transfer.getUserId() != null) {
                notifications.publish(transfer.getUserId(), NotificationType.TRANSFER_RELEASED, link);
            }
        } else if (transfer.getStatus() == Status.HELD && transfer.getUserId() != null) {
            notifications.publish(transfer.getUserId(), NotificationType.TRANSFER_HELD, link);
        } else if (transfer.getStatus() == Status.CANCELLED && transfer.getUserId() != null) {
            notifications.publish(transfer.getUserId(), NotificationType.TRANSFER_CANCELLED, link);
        } else if (transfer.getStatus() == Status.EXPIRED && transfer.getUserId() != null) {
            notifications.publish(transfer.getUserId(), NotificationType.TRANSFER_EXPIRED, link);
        }
    }

    void interventionClosed(TransferEntity transfer, Instant now) {
        UUID id = UUID.randomUUID();
        var envelope = Map.of("eventId", id, "type", "intervention.closed", "schemaVersion", SCHEMA_VERSION,
                "transferId", transfer.getId(), "transferVersion", transfer.getVersion(), "occurredAt", now,
                "payload", Map.of("status", "CLOSED"));
        outbox.append(id, "intervention.closed", "intervention.closed", envelope, SCHEMA_VERSION);
    }
}
