package com.scamintervention.platform.features.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.notification.PushSender.Push;
import com.scamintervention.platform.features.notification.PushSender.PushResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/**
 * P6 AC-3 (payload), AC-5 / D-3 (error mapping) and the OAuth2 flow, against an in-process HTTP
 * server standing in for fcm.googleapis.com and Google's token endpoint (external boundaries).
 */
class FcmPushSenderTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Push PUSH = Push.of(NotificationType.SECURITY_PASSWORD_CHANGED,
            UUID.fromString("11111111-2222-3333-4444-555555555555"));

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokenCalls = new AtomicInteger();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    // ---- AC-3: what FCM receives ----

    @Test
    void postsOneMessageToTheProjectWithChannelPriorityAndDataButNoSecrets() throws IOException {
        String base = start(200, "{\"name\":\"projects/p/messages/1\"}", null, 0);
        FcmPushSender sender = new FcmPushSender(base, "fraud-detection-test", () -> "access-1", Duration.ofSeconds(2), false, JSON);

        PushResult result = sender.send("device-token-abcdefgh", PUSH);

        assertThat(result).isInstanceOf(PushResult.Sent.class);
        assertThat(paths).containsExactly("/v1/projects/fraud-detection-test/messages:send");
        assertThat(authorizations).containsExactly("Bearer access-1");
        String body = bodies.get(0);
        assertThat(JsonPath.<String>read(body, "$.message.token")).isEqualTo("device-token-abcdefgh");
        // Data-only on Android (the app presents it, so a tap on a killed app keeps the data); alert via APNs on iOS.
        assertThat(body).doesNotContain("\"notification\"");
        assertThat(JsonPath.<String>read(body, "$.message.data.title")).isEqualTo("Mật khẩu đã được đổi");
        assertThat(JsonPath.<String>read(body, "$.message.data.message")).startsWith("Mật khẩu tài khoản của bạn vừa được đổi.");
        assertThat(JsonPath.<String>read(body, "$.message.data.channelId")).isEqualTo("transfers");
        assertThat(JsonPath.<String>read(body, "$.message.android.priority")).isEqualTo("HIGH");
        assertThat(JsonPath.<String>read(body, "$.message.apns.payload.aps.alert.title")).isEqualTo("Mật khẩu đã được đổi");
        assertThat(JsonPath.<String>read(body, "$.message.data.type")).isEqualTo("SECURITY_PASSWORD_CHANGED");
        assertThat(JsonPath.<String>read(body, "$.message.data.eventId")).isEqualTo("11111111-2222-3333-4444-555555555555");
        assertThat(JsonPath.<String>read(body, "$.message.apns.headers.apns-priority")).isEqualTo("10");
        assertThat(body).doesNotContain("validate_only");
    }

    // ---- P17 AC-10: a transfer notice carries its transfer id so a tap can open it ----

    @Test
    void aTransferNoticeCarriesItsTransferIdAndOtherNoticesDoNot() throws IOException {
        String base = start(200, "{}", null, 0);
        FcmPushSender sender = new FcmPushSender(base, "p", () -> "a", Duration.ofSeconds(2), false, JSON);
        UUID transfer = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee");

        sender.send("t", Push.of(NotificationType.TRANSFER_HELD, UUID.randomUUID(), Map.of("transferId", transfer.toString())));
        sender.send("t", Push.of(NotificationType.TRANSFER_HELD, UUID.randomUUID(), Map.of("transferId", "not-a-uuid")));
        sender.send("t", PUSH);

        assertThat(JsonPath.<String>read(bodies.get(0), "$.message.data.transferId")).isEqualTo(transfer.toString());
        assertThat(bodies.get(1)).as("a malformed id is dropped, the notice still goes").doesNotContain("transferId");
        assertThat(bodies.get(2)).doesNotContain("transferId");
    }

    @Test
    void validateOnlyIsSentWhenConfigured() throws IOException {
        String base = start(200, "{}", null, 0);
        new FcmPushSender(base, "p", () -> "a", Duration.ofSeconds(2), true, JSON).send("t", PUSH);
        assertThat(JsonPath.<Boolean>read(bodies.get(0), "$.validate_only")).isTrue();
    }

    // ---- AC-5 / D-3: error mapping (https://firebase.google.com/docs/cloud-messaging/error-codes) ----

    @Test
    void unregisteredIsADeadToken() {
        assertThat(classify(404, fcmError(404, "NOT_FOUND", "UNREGISTERED", null))).isInstanceOf(PushResult.InvalidToken.class);
    }

    @Test
    void invalidArgumentAboutTheTokenIsADeadTokenButAboutThePayloadIsAConfigError() {
        String tokenViolation = "{\"error\":{\"code\":400,\"status\":\"INVALID_ARGUMENT\",\"message\":\"Invalid value\","
                + "\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\"INVALID_ARGUMENT\"},"
                + "{\"@type\":\"type.googleapis.com/google.rpc.BadRequest\",\"fieldViolations\":[{\"field\":\"message.token\","
                + "\"description\":\"Invalid registration token\"}]}]}}";
        String messageOnly = fcmError(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT",
                "The registration token is not a valid FCM registration token");
        String payload = fcmError(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT", "Invalid JSON payload received.");

        assertThat(classify(400, tokenViolation)).isInstanceOf(PushResult.InvalidToken.class);
        assertThat(classify(400, messageOnly)).isInstanceOf(PushResult.InvalidToken.class);
        assertThat(classify(400, payload)).isInstanceOf(PushResult.ConfigError.class);
    }

    @Test
    void credentialAndProjectProblemsAreConfigErrorsThatKeepTheToken() {
        assertThat(classify(403, fcmError(403, "PERMISSION_DENIED", "SENDER_ID_MISMATCH", null))).isInstanceOf(PushResult.ConfigError.class);
        assertThat(classify(401, fcmError(401, "UNAUTHENTICATED", "THIRD_PARTY_AUTH_ERROR", null))).isInstanceOf(PushResult.ConfigError.class);
        assertThat(classify(401, "")).isInstanceOf(PushResult.ConfigError.class);
        assertThat(classify(404, "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\",\"message\":\"Requested entity was not found.\"}}"))
                .as("wrong project id, not a dead token").isInstanceOf(PushResult.ConfigError.class);
    }

    @Test
    void quotaAndServerErrorsAreRetryableHonouringRetryAfterSeconds() {
        PushResult quota = sender().classify(429, fcmError(429, "RESOURCE_EXHAUSTED", "QUOTA_EXCEEDED", null), Optional.of("12"));
        assertThat(quota).isEqualTo(new PushResult.Retryable("QUOTA_EXCEEDED", Duration.ofSeconds(12)));
        assertThat(classify(503, fcmError(503, "UNAVAILABLE", "UNAVAILABLE", null))).isInstanceOf(PushResult.Retryable.class);
        assertThat(classify(500, "<html>oops</html>")).isInstanceOf(PushResult.Retryable.class);
        assertThat(FcmPushSender.retryAfter(Optional.of("Wed, 21 Oct 2026 07:28:00 GMT"))).isNull();
    }

    @Test
    void aSlowServerOrNothingListeningIsRetryableNotAHang() throws IOException {
        FcmPushSender slow = new FcmPushSender(start(200, "{}", null, 3_000), "p", () -> "a", Duration.ofMillis(300), false, JSON);
        long started = System.nanoTime();
        assertThat(slow.send("t", PUSH)).isInstanceOf(PushResult.Retryable.class);
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(2_500);

        FcmPushSender refused = new FcmPushSender("http://127.0.0.1:1", "p", () -> "a", Duration.ofMillis(500), false, JSON);
        assertThat(refused.send("t", PUSH)).isInstanceOf(PushResult.Retryable.class);
    }

    @Test
    void anUnreachableTokenEndpointIsRetryable() {
        FcmPushSender sender = new FcmPushSender("http://127.0.0.1:1", "p", () -> {
            throw new IOException("token endpoint down");
        }, Duration.ofMillis(500), false, JSON);
        assertThat(sender.send("t", PUSH)).isEqualTo(new PushResult.Retryable("auth_unavailable", null));
    }

    // ---- OAuth2 from a service account key (google-auth-library) ----

    @Test
    void serviceAccountKeyIsExchangedForABearerTokenOnceAndReused(@TempDir Path dir) throws Exception {
        String base = start(200, "{}", "{\"access_token\":\"ya29.test-access\",\"expires_in\":3600,\"token_type\":\"Bearer\"}", 0);
        Path key = dir.resolve("service-account.json");
        Files.writeString(key, serviceAccountJson(base + "/token"));
        FcmPushSender sender = new FcmPushSender(base, "p", FcmPushSender.serviceAccount(key), Duration.ofSeconds(2), false, JSON);

        sender.send("t1", PUSH);
        sender.send("t2", PUSH);

        assertThat(authorizations).containsExactly("Bearer ya29.test-access", "Bearer ya29.test-access");
        assertThat(tokenCalls.get()).as("token cached until close to expiry").isEqualTo(1);
    }

    @Test
    void aFileThatIsNotAServiceAccountKeyFailsWithoutEchoingIt(@TempDir Path dir) throws IOException {
        Path key = dir.resolve("bad.json");
        Files.writeString(key, "{\"type\":\"service_account\",\"private_key\":\"SECRET-MATERIAL\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> FcmPushSender.serviceAccount(key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIREBASE_SERVICE_ACCOUNT_FILE")
                .hasMessageNotContaining("SECRET-MATERIAL");
    }

    // ---- helpers ----

    private FcmPushSender sender() {
        return new FcmPushSender("http://127.0.0.1:1", "p", () -> "a", Duration.ofSeconds(1), false, JSON);
    }

    private PushResult classify(int status, String body) {
        return sender().classify(status, body, Optional.empty());
    }

    private static String fcmError(int code, String status, String errorCode, String message) {
        return "{\"error\":{\"code\":" + code + ",\"status\":\"" + status + "\""
                + (message == null ? "" : ",\"message\":\"" + message + "\"")
                + ",\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\""
                + errorCode + "\"}]}}";
    }

    private String start(int status, String fcmBody, String tokenBody, long delayMillis) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String requestBody;
            try (InputStream in = exchange.getRequestBody()) {
                requestBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            byte[] response;
            if (exchange.getRequestURI().getPath().equals("/token")) {
                tokenCalls.incrementAndGet();
                response = tokenBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
            } else {
                paths.add(exchange.getRequestURI().getPath());
                authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                bodies.add(requestBody);
                if (delayMillis > 0) {
                    try {
                        Thread.sleep(delayMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                response = fcmBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
            }
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** A throwaway key generated for this test only; it never leaves the temp directory. */
    private static String serviceAccountJson(String tokenUri) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return JSON.writeValueAsString(Map.of(
                "type", "service_account",
                "project_id", "p",
                "private_key_id", "test-key",
                "private_key", pem,
                "client_email", "push@p.iam.gserviceaccount.com",
                "client_id", "1",
                "token_uri", tokenUri));
    }
}
