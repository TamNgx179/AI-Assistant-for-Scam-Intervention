package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P6 devices API and the api side of notifications over real HTTP, PostgreSQL, Redis and
 * RabbitMQ: registration rules, deletion, the TEST notice, and security notices published only
 * after a successful commit.
 */
@ApiIntegrationTest
class DeviceApiIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    CapturingMailSender mail;

    // ---- AC-1 / EC-1 ----

    @Test
    void registeringATokenStoresOneRowAndRegisteringItAgainOnlyRefreshesIt() {
        User user = newUser();
        String token = newToken();

        assertThat(register(user, token, "ANDROID").statusCode()).isEqualTo(204);
        Timestamp firstSeen = lastSeen(token);
        assertThat(rowsFor(user)).containsExactly(token);

        pause(20);
        assertThat(register(user, token, "IOS").statusCode()).isEqualTo(204);

        assertThat(rowsFor(user)).containsExactly(token);
        assertThat(lastSeen(token)).isAfter(firstSeen);
        assertThat(jdbc.queryForObject("select platform from device_token where token = ?", String.class, token)).isEqualTo("IOS");
    }

    // ---- EC-2 ----

    @Test
    void aTokenRegisteredByAnotherAccountMovesToThatAccount() {
        User first = newUser();
        User second = newUser();
        String token = newToken();
        register(first, token, "ANDROID");

        assertThat(register(second, token, "ANDROID").statusCode()).isEqualTo(204);

        assertThat(rowsFor(first)).isEmpty();
        assertThat(rowsFor(second)).containsExactly(token);
    }

    // ---- EC-3 ----

    @Test
    void theEleventhDeviceDropsTheLeastRecentlySeenOne() {
        User user = newUser();
        String oldest = newToken();
        register(user, oldest, "ANDROID");
        for (int i = 0; i < 9; i++) {
            pause(5);
            register(user, newToken(), "ANDROID");
        }
        assertThat(rowsFor(user)).hasSize(10).contains(oldest);

        pause(5);
        String eleventh = newToken();
        register(user, eleventh, "IOS");

        assertThat(rowsFor(user)).hasSize(10).contains(eleventh).doesNotContain(oldest);
    }

    // ---- EC-4 / D-2 ----

    @Test
    void invalidTokensAndPlatformsAreValidationErrorsWithStableFieldCodes() {
        User user = newUser();
        String longToken = "a".repeat(4097);
        for (String body : List.of(
                "{\"token\":\"\",\"platform\":\"ANDROID\"}",
                "{\"token\":\"has space\",\"platform\":\"ANDROID\"}",
                "{\"token\":\"" + longToken + "\",\"platform\":\"ANDROID\"}",
                "{\"platform\":\"ANDROID\"}")) {
            HttpResponse<String> response = Http.send(Http.authedPostJson(port, user.access, "/v1/devices", body));
            AuthFlowIT.assertProblem(response, 400, "VALIDATION_FAILED");
            assertThat(JsonPath.<String>read(response.body(), "$.errors[0].code")).isEqualTo("DEVICE_TOKEN_INVALID");
        }
        for (String body : List.of("{\"token\":\"ok-token\",\"platform\":\"WEB\"}", "{\"token\":\"ok-token\"}")) {
            HttpResponse<String> response = Http.send(Http.authedPostJson(port, user.access, "/v1/devices", body));
            AuthFlowIT.assertProblem(response, 400, "VALIDATION_FAILED");
            assertThat(JsonPath.<String>read(response.body(), "$.errors[0].code")).isEqualTo("PLATFORM_INVALID");
        }
        assertThat(register(user, "b".repeat(4096), "ANDROID").statusCode()).as("4096 is the maximum").isEqualTo(204);
        assertThat(rowsFor(user)).hasSize(1);
    }

    // ---- AC-2 / EC-5 ----

    @Test
    void deletingRemovesOnlyTheCallersOwnToken() {
        User owner = newUser();
        User other = newUser();
        String token = newToken();
        register(owner, token, "ANDROID");

        assertThat(unregister(other, token).statusCode()).isEqualTo(204);
        assertThat(rowsFor(owner)).containsExactly(token);
        assertThat(unregister(other, newToken()).statusCode()).as("unknown token").isEqualTo(204);

        assertThat(unregister(owner, token).statusCode()).isEqualTo(204);
        assertThat(rowsFor(owner)).isEmpty();
    }

    // ---- NC-1 ----

    @Test
    void devicesNeedATokenAndAreOpenToReviewers() {
        assertThat(Http.send(Http.postJson(port, "/v1/devices", "{\"token\":\"x\",\"platform\":\"ANDROID\"}")).statusCode())
                .isEqualTo(401);
        HttpResponse<String> login = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        assertThat(login.statusCode()).isEqualTo(200);
        String reviewer = JsonPath.read(login.body(), "$.accessToken");
        assertThat(Http.send(Http.authedPostJson(port, reviewer, "/v1/devices",
                "{\"token\":\"" + newToken() + "\",\"platform\":\"ANDROID\"}")).statusCode()).isEqualTo(204);
    }

    // ---- AC-4 ----

    @Test
    void theTestNoticeIsPublishedForTheCallerAndLimitedToThreeAMinute() {
        User user = newUser();
        register(user, newToken(), "ANDROID");

        HttpResponse<String> accepted = Http.send(Http.authedPostJson(port, user.access, "/v1/devices/test", ""));

        assertThat(accepted.statusCode()).isEqualTo(202);
        Message message = NotificationQueue.await(rabbit, user.id, "TEST");
        String body = NotificationQueue.body(message);
        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("notification.test");
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(JsonPath.read(body, "$.eventId"));
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(JsonPath.<String>read(body, "$.createdAt")).isNotBlank();

        assertThat(Http.send(Http.authedPostJson(port, user.access, "/v1/devices/test", "")).statusCode()).isEqualTo(202);
        assertThat(Http.send(Http.authedPostJson(port, user.access, "/v1/devices/test", "")).statusCode()).isEqualTo(202);
        AuthFlowIT.assertProblem(Http.send(Http.authedPostJson(port, user.access, "/v1/devices/test", "")), 429, "RATE_LIMITED");
    }

    // ---- AC-3 (api side) / EC-10 ----

    @Test
    void aPasswordResetPublishesTheSecurityNoticeAndAWrongCodePublishesNothing() {
        User user = newUser();
        register(user, newToken(), "ANDROID");
        Http.send(Http.postJson(port, "/v1/auth/password/otp", "{\"email\":\"" + user.email + "\"}"));
        String code = mail.awaitCode(user.email, 1);
        String wrong = code.equals("000000") ? "111111" : "000000";

        AuthFlowIT.assertProblem(reset(user.email, wrong), 400, "OTP_INVALID");
        assertThat(NotificationQueue.find(rabbit, user.id, "SECURITY_PASSWORD_CHANGED", Duration.ofSeconds(1)))
                .as("no reset, no notice").isEmpty();

        assertThat(reset(user.email, code).statusCode()).isEqualTo(204);

        Message message = NotificationQueue.await(rabbit, user.id, "SECURITY_PASSWORD_CHANGED");
        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("notification.security_password_changed");
        assertThat(NotificationQueue.body(message)).doesNotContain(user.email).doesNotContain(code);
    }

    // ---- helpers ----

    record User(String id, String email, String access) {
    }

    private User newUser() {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"Thiết bị\",\"username\":\""
                        + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new User(JsonPath.read(response.body(), "$.user.id"), email, JsonPath.read(response.body(), "$.accessToken"));
    }

    static String newToken() {
        return "fcm-" + UUID.randomUUID() + ":APA91b" + UUID.randomUUID().toString().replace("-", "");
    }

    private HttpResponse<String> register(User user, String token, String platform) {
        return Http.send(Http.authedPostJson(port, user.access, "/v1/devices",
                "{\"token\":\"" + token + "\",\"platform\":\"" + platform + "\"}"));
    }

    private HttpResponse<String> unregister(User user, String token) {
        return Http.send(Http.bearer(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/devices"))
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString("{\"token\":\"" + token + "\"}")), user.access));
    }

    private HttpResponse<String> reset(String email, String code) {
        return Http.send(Http.postJson(port, "/v1/auth/password/reset",
                "{\"email\":\"" + email + "\",\"otp\":\"" + code + "\",\"newPassword\":\"matkhau-moi-9\"}"));
    }

    private List<String> rowsFor(User user) {
        return jdbc.queryForList("select token from device_token where user_id = ?::uuid order by last_seen_at", String.class,
                user.id);
    }

    private Timestamp lastSeen(String token) {
        return jdbc.queryForObject("select last_seen_at from device_token where token = ?", Timestamp.class, token);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
