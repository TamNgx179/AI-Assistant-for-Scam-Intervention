package com.scamintervention.platform.features.notification;

import java.time.Duration;
import java.util.UUID;

/** Sends one push to one device. The outbound boundary of the notification feature (FCM in production). */
public interface PushSender {

    PushResult send(String token, Push push);

    /**
     * What a device shows. {@code type}, {@code eventId} and, for transfer notices, {@code transferId}
     * travel in the data payload so a tap can open that transfer. The app still fetches the transfer
     * with the user's own token, so the id grants nothing by itself.
     */
    record Push(NotificationType type, UUID eventId, String title, String body, UUID transferId) {

        static Push of(NotificationType type, UUID eventId) {
            return new Push(type, eventId, type.title(), type.body(), null);
        }

        /** Takes {@code transferId} from the request's params when it is a valid UUID; anything else is ignored. */
        static Push of(NotificationType type, UUID eventId, java.util.Map<String, String> params) {
            UUID transferId = null;
            String raw = params == null ? null : params.get(TRANSFER_ID);
            if (raw != null) {
                try {
                    transferId = UUID.fromString(raw);
                } catch (IllegalArgumentException ignored) {
                    // A malformed id is dropped: the notice still shows, the tap just opens the app.
                }
            }
            return new Push(type, eventId, type.title(), type.body(), transferId);
        }
    }

    /** Param / data key carrying the transfer a notice is about. */
    String TRANSFER_ID = "transferId";

    /** How one send ended; drives what the worker does next. */
    sealed interface PushResult {

        /** Accepted by FCM (or written to the log). */
        record Sent() implements PushResult {
        }

        /** The token is dead or malformed: delete it, never retry. */
        record InvalidToken(String reason) implements PushResult {
        }

        /** Temporary: retry later, after {@code retryAfter} when the server said so (may be null). */
        record Retryable(String reason, Duration retryAfter) implements PushResult {
        }

        /** Our credentials, project or payload are wrong: keep the token, stop, dead-letter. */
        record ConfigError(String reason) implements PushResult {
        }
    }
}
