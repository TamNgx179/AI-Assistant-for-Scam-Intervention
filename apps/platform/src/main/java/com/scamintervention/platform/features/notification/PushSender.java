package com.scamintervention.platform.features.notification;

import java.time.Duration;
import java.util.UUID;

/** Sends one push to one device. The outbound boundary of the notification feature (FCM in production). */
public interface PushSender {

    PushResult send(String token, Push push);

    /** What a device shows. {@code type} and {@code eventId} travel in the data payload for the app. */
    record Push(NotificationType type, UUID eventId, String title, String body) {

        static Push of(NotificationType type, UUID eventId) {
            return new Push(type, eventId, type.title(), type.body());
        }
    }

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
