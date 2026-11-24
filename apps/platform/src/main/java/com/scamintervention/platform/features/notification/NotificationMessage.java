package com.scamintervention.platform.features.notification;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * The request the api puts on {@code transfer.events} and the worker turns into pushes.
 * {@code type} stays a string on the wire so an unknown value can be dead-lettered rather than
 * failing deserialisation.
 */
record NotificationMessage(UUID eventId, UUID userId, String type, Map<String, String> params, Instant createdAt) {
}
