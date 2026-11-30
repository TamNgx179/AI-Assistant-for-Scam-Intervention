package com.scamintervention.platform.features.notification;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * FCM HTTP v1: one {@code messages:send} call per token, authorised with an OAuth2 access token
 * minted from the service account (cached by google-auth-library until close to expiry).
 * Error mapping follows https://firebase.google.com/docs/cloud-messaging/error-codes.
 * Neither the access token nor the registration token is ever logged in full.
 */
final class FcmPushSender implements PushSender {

    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    static final String ANDROID_CHANNEL = "transfers";
    private static final Logger log = LoggerFactory.getLogger(FcmPushSender.class);

    /** Supplies a valid bearer token; IOException when Google's token endpoint cannot be reached. */
    @FunctionalInterface
    interface AccessTokens {
        String current() throws IOException;
    }

    private final URI endpoint;
    private final AccessTokens accessTokens;
    private final Duration timeout;
    private final boolean validateOnly;
    private final JsonMapper json;
    private final HttpClient http;

    FcmPushSender(String baseUrl, String projectId, AccessTokens accessTokens, Duration timeout, boolean validateOnly,
            JsonMapper json) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.endpoint = URI.create(base + "/v1/projects/" + projectId + "/messages:send");
        this.accessTokens = accessTokens;
        this.timeout = timeout;
        this.validateOnly = validateOnly;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /** Access tokens from a service account JSON key file, scoped to FCM. */
    static AccessTokens serviceAccount(Path file) {
        GoogleCredentials credentials;
        try (InputStream in = Files.newInputStream(file)) {
            credentials = ServiceAccountCredentials.fromStream(in).createScoped(List.of(SCOPE));
        } catch (IOException e) {
            // The message may quote the file; keep only the type and the path the operator set.
            throw new IllegalStateException("FIREBASE_SERVICE_ACCOUNT_FILE is not a valid service account key ("
                    + e.getClass().getSimpleName() + ")");
        }
        return () -> {
            synchronized (credentials) {
                credentials.refreshIfExpired();
                return credentials.getAccessToken().getTokenValue();
            }
        };
    }

    @Override
    public PushResult send(String token, Push push) {
        String bearer;
        try {
            bearer = accessTokens.current();
        } catch (IOException | RuntimeException e) {
            log.warn("push_auth_failed ({})", e.getClass().getSimpleName());
            return new PushResult.Retryable("auth_unavailable", null);
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + bearer)
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body(token, push), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new PushResult.Retryable("network_" + e.getClass().getSimpleName(), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PushResult.Retryable("interrupted", null);
        }
        return classify(response.statusCode(), response.body(), response.headers().firstValue("Retry-After"));
    }

    /**
     * Android gets a data-only, high-priority message: the app's notification library (expo-notifications)
     * then shows it itself, even when the app was killed, and a tap reaches the app with the data
     * (transferId). With a top-level "notification" block Android would draw it instead and a tap on
     * a killed app would lose the data. iOS shows the alert from the APNs block.
     */
    String body(String token, Push push) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("token", token);
        Map<String, String> data = new LinkedHashMap<>();
        data.put("type", push.type().name());
        data.put("eventId", push.eventId().toString());
        if (push.transferId() != null) {
            data.put(PushSender.TRANSFER_ID, push.transferId().toString());
        }
        if (push.conversationId() != null) {
            data.put(PushSender.CONVERSATION_ID, push.conversationId().toString());
        }
        // Keys read by expo-notifications to present a data-only message on Android.
        data.put("title", push.title());
        data.put("message", push.body());
        data.put("channelId", ANDROID_CHANNEL);
        message.put("data", data);
        message.put("android", Map.of("priority", "HIGH"));
        message.put("apns", Map.of(
                "headers", Map.of("apns-priority", "10"),
                "payload", Map.of("aps", Map.of("alert", Map.of("title", push.title(), "body", push.body()), "sound", "default"))));
        Map<String, Object> root = new LinkedHashMap<>();
        if (validateOnly) {
            root.put("validate_only", true);
        }
        root.put("message", message);
        return json.writeValueAsString(root);
    }

    PushResult classify(int status, String responseBody, Optional<String> retryAfterHeader) {
        if (status >= 200 && status < 300) {
            return new PushResult.Sent();
        }
        FcmError error = parse(responseBody);
        String errorCode = error.fcmErrorCode();
        String label = (errorCode != null ? errorCode : error.status() != null ? error.status() : "HTTP_" + status);
        // A bare 404 without UNREGISTERED is a wrong project id or URL: a config error, not a dead token.
        if ("UNREGISTERED".equals(errorCode)) {
            return new PushResult.InvalidToken(label);
        }
        if ("SENDER_ID_MISMATCH".equals(errorCode) || "THIRD_PARTY_AUTH_ERROR".equals(errorCode)
                || status == 401 || status == 403) {
            return new PushResult.ConfigError(label);
        }
        if ("INVALID_ARGUMENT".equals(errorCode) || status == 400) {
            // INVALID_ARGUMENT is about the token only when FCM points at message.token; otherwise our payload is wrong.
            return error.aboutToken() ? new PushResult.InvalidToken(label) : new PushResult.ConfigError(label);
        }
        if (status == 429 || status >= 500) {
            return new PushResult.Retryable(label, retryAfter(retryAfterHeader));
        }
        return new PushResult.ConfigError(label);
    }

    private FcmError parse(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return FcmError.EMPTY;
        }
        try {
            ErrorEnvelope envelope = json.readValue(responseBody, ErrorEnvelope.class);
            return envelope == null || envelope.error() == null ? FcmError.EMPTY : envelope.error();
        } catch (JacksonException notJson) {
            return FcmError.EMPTY;
        }
    }

    /** Retry-After in seconds (the form FCM uses); an HTTP date or garbage is ignored. */
    static Duration retryAfter(Optional<String> header) {
        return header.map(String::trim).filter(value -> value.matches("\\d{1,6}"))
                .map(value -> Duration.ofSeconds(Long.parseLong(value))).orElse(null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorEnvelope(FcmError error) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FcmError(Integer code, String message, String status, List<Map<String, Object>> details) {

        static final FcmError EMPTY = new FcmError(null, null, null, List.of());

        /** {@code details[@type=...FcmError].errorCode}, or the canonical status when FCM gives none. */
        String fcmErrorCode() {
            if (details != null) {
                for (Map<String, Object> detail : details) {
                    Object type = detail.get("@type");
                    Object code = detail.get("errorCode");
                    if (type != null && type.toString().endsWith("google.firebase.fcm.v1.FcmError") && code != null) {
                        return code.toString();
                    }
                }
            }
            return status;
        }

        boolean aboutToken() {
            if (details != null) {
                for (Map<String, Object> detail : details) {
                    if (detail.get("fieldViolations") instanceof List<?> violations) {
                        for (Object violation : violations) {
                            if (violation instanceof Map<?, ?> map && "message.token".equals(String.valueOf(map.get("field")))) {
                                return true;
                            }
                        }
                    }
                }
            }
            return message != null && message.toLowerCase(java.util.Locale.ROOT).contains("registration token");
        }
    }
}
