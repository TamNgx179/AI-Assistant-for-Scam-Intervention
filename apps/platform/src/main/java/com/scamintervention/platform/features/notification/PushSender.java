package com.scamintervention.platform.features.notification;

import java.time.Duration;
import java.util.UUID;

/** Sends one push to one device. The outbound boundary of the notification feature (FCM in production). */
public interface PushSender {

    PushResult send(String token, Push push);

    /**
     * What a device shows. {@code type}, {@code eventId} and, for transfer or chat notices,
     * {@code transferId} / {@code conversationId} travel in the data payload so a tap can open that
     * screen. The app still fetches it with the user's own token, so an id grants nothing by itself.
     */
    record Push(NotificationType type, UUID eventId, String title, String body, UUID transferId, UUID conversationId) {

        static Push of(NotificationType type, UUID eventId) {
            return new Push(type, eventId, type.title(), type.body(), null, null);
        }

        /** Takes the ids from the request's params when they are valid UUIDs; anything else is ignored. */
        static Push of(NotificationType type, UUID eventId, java.util.Map<String, String> params) {
            return new Push(type, eventId, type.title(), type.body(), uuid(params, TRANSFER_ID), uuid(params, CONVERSATION_ID));
        }

        private static UUID uuid(java.util.Map<String, String> params, String key) {
            String raw = params == null ? null : params.get(key);
            if (raw == null) {
                return null;
            }
            try {
                return UUID.fromString(raw);
            } catch (IllegalArgumentException ignored) {
                // A malformed id is dropped: the notice still shows, the tap just opens the app.
                return null;
            }
        }
    }

    /** Param / data key carrying the transfer a notice is about. */
    String TRANSFER_ID = "transferId";

    /** Param / data key carrying the conversation a chat notice is about (P18). */
    String CONVERSATION_ID = "conversationId";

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
