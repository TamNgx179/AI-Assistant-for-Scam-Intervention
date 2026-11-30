package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;
import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Real HTTP and PostgreSQL proofs of PIN ownership, recovery, lockout and transfer enforcement. */
@ApiIntegrationTest
@org.springframework.test.context.TestPropertySource(properties = "app.auth.rate-limit.account-security-per-user=100")
class PinIT {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired CapturingMailSender mail;

    record User(String id, String access, String email) { }

    User register() {
        String email = AuthFlowIT.newEmail();
        var response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"), email);
    }

    HttpResponse<String> call(User user, String method, String path, String body) {
        return Http.send(Http.bearer(Http.postJson(port, path, body)
                .method(method, HttpRequest.BodyPublishers.ofString(body)), user.access()));
    }

    HttpResponse<String> create(User user, String pin) {
        return call(user, "PUT", "/v1/me/pin", "{\"pin\":\"" + pin + "\"}");
    }

    HttpResponse<String> change(User user, String oldPin, String newPin) {
        return call(user, "POST", "/v1/me/pin/change", "{\"currentPin\":\"" + oldPin + "\",\"newPin\":\"" + newPin + "\"}");
    }

    @Test void createsOnlyOnceAndStoresHashAndReportsPinSet() {
        User user = register();
        assertThat(JsonPath.<Boolean>read(Http.send(Http.bearer(Http.get(port, "/v1/me"), user.access())).body(), "$.pinSet")).isFalse();
        assertThat(create(user, "739184").statusCode()).isEqualTo(204);
        String hash = jdbc.queryForObject("select pin_hash from app_user where id = ?::uuid", String.class, user.id());
        assertThat(hash).doesNotContain("739184");
        assertThat(encoder.matches("739184", hash)).isTrue();
        assertThat(JsonPath.<Boolean>read(Http.send(Http.bearer(Http.get(port, "/v1/me"), user.access())).body(), "$.pinSet")).isTrue();
        assertProblem(create(user, "835179"), 409, "PIN_ALREADY_SET");
    }

    @Test void rejectsWeakAndMalformedPinsAndProtectsRoutes() {
        User user = register();
        for (String pin : new String[]{"111111", "123456", "543210", "654321", "121212", "123123", "000000"}) {
            assertProblem(create(user, pin), 400, "PIN_TOO_WEAK");
        }
        for (String pin : new String[]{"12345", "１２３４５６", "73918x", "12a456"}) assertProblem(create(user, pin), 400, "VALIDATION_FAILED");
        assertThat(Http.send(Http.postJson(port, "/v1/me/pin/change", "{}")).statusCode()).isEqualTo(401);
        var reviewer = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        User staff = new User("", JsonPath.read(reviewer.body(), "$.accessToken"), "");
        assertProblem(create(staff, "739184"), 403, "FORBIDDEN");
    }

    @Test void failuresCommitAcrossRefusalsSuccessResetsAndFifthFailureLocks() {
        User user = register();
        assertThat(create(user, "739184").statusCode()).isEqualTo(204);
        for (int i = 0; i < 4; i++) assertProblem(change(user, "835179", "628491"), 403, "PIN_INVALID");
        assertThat(change(user, "739184", "628491").statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select pin_failures from app_user where id = ?::uuid", Integer.class, user.id())).isZero();
        for (int i = 0; i < 5; i++) assertProblem(change(user, "835179", "739184"), 403, "PIN_INVALID");
        var locked = change(user, "628491", "739184");
        assertProblem(locked, 429, "PIN_LOCKED");
        assertThat(Long.parseLong(locked.headers().firstValue("Retry-After").orElseThrow())).isBetween(890L, 901L);
        assertThat(call(user, "POST", "/v1/me/pin/reset", "{\"newPin\":\"739184\",\"password\":\"matkhau2024\"}").statusCode()).isEqualTo(204);
        assertThat(change(user, "739184", "628491").statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where type = 'SECURITY_PIN_CHANGED' "
                + "and payload->>'userId' = ?", Integer.class, user.id())).isEqualTo(3);
    }

    @Test void passwordAndGoogleOtpResetsUseSeparateProofAndCodesAreSingleUse() {
        User passwordUser = register();
        assertProblem(call(passwordUser, "POST", "/v1/me/pin/reset/otp", "{}"), 409, "PIN_RESET_USE_PASSWORD");
        assertProblem(call(passwordUser, "POST", "/v1/me/pin/reset", "{\"newPin\":\"739184\",\"password\":\"wrong\"}"), 403, "PASSWORD_INVALID");
        assertProblem(call(passwordUser, "POST", "/v1/me/pin/reset", "{\"newPin\":\"739184\",\"password\":\""
                + "đ".repeat(50) + "\"}"), 403, "PASSWORD_INVALID");
        User google = register();
        jdbc.update("update app_user set password_hash = null, google_sub = ? where id = ?::uuid", UUID.randomUUID().toString(), google.id());
        assertThat(call(google, "POST", "/v1/me/pin/reset/otp", "{}").statusCode()).isEqualTo(202);
        String code = mail.awaitCode(google.email(), 1);
        assertProblem(call(google, "POST", "/v1/me/pin/reset", "{\"newPin\":\"739184\",\"password\":\"matkhau2024\"}"), 400, "OTP_INVALID");
        String body = "{\"newPin\":\"739184\",\"otp\":\"" + code + "\"}";
        assertThat(call(google, "POST", "/v1/me/pin/reset", body).statusCode()).isEqualTo(204);
        assertProblem(call(google, "POST", "/v1/me/pin/reset", body), 400, "OTP_INVALID");
    }

    @Test void transferRequiresCorrectPinEvenWhenReplayingAndInvalidPinDoesNotClaimKey() {
        User user = register();
        User recipient = register();
        String account = jdbc.queryForObject("select account_number from app_user where id=?::uuid", String.class, recipient.id());
        String body = TransferIT.body(account, TransferIT.AMOUNT, TransferIT.CALM, null);
        String key = UUID.randomUUID().toString();
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body).header("Idempotency-Key", key), user.access())), 409, "PIN_NOT_SET");
        assertThat(create(user, "739184").statusCode()).isEqualTo(204);
        String invalid = body.replace("739184", "835179");
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", invalid).header("Idempotency-Key", key), user.access())), 403, "PIN_INVALID");
        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, user.id())).isZero();
        assertThat(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body).header("Idempotency-Key", key), user.access()))
                .statusCode()).isEqualTo(201);
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", invalid).header("Idempotency-Key", key), user.access())), 403, "PIN_INVALID");
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body.replace("\"pin\":\"739184\",", ""))
                .header("Idempotency-Key", key), user.access())), 400, "VALIDATION_FAILED");
    }

    @Test void parallelFailuresAndCompetingChangesCannotBypassLockoutOrReuseOldPin() throws Exception {
        User user = register();
        assertThat(create(user, "739184").statusCode()).isEqualTo(204);
        for (var response : TransferIT.parallel(5, () -> change(user, "835179", "628491"))) {
            assertProblem(response, 403, "PIN_INVALID");
        }
        assertProblem(change(user, "739184", "628491"), 429, "PIN_LOCKED");
        assertThat(call(user, "POST", "/v1/me/pin/reset", "{\"newPin\":\"739184\",\"password\":\"matkhau2024\"}").statusCode()).isEqualTo(204);
        var changes = TransferIT.parallel(2, () -> change(user, "739184", "628491"));
        assertThat(changes.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(204, 403);
        String hash = jdbc.queryForObject("select pin_hash from app_user where id=?::uuid", String.class, user.id());
        assertThat(encoder.matches("628491", hash)).isTrue();
        assertThat(jdbc.queryForObject("select pin_failures from app_user where id=?::uuid", Integer.class, user.id())).isEqualTo(1);
    }

    @Test void concurrentOtpRequestsIssueOnlyOneCodeWithinTheCooldown() throws Exception {
        User user = register();
        jdbc.update("update app_user set password_hash=null, google_sub=? where id=?::uuid", UUID.randomUUID().toString(), user.id());
        for (var response : TransferIT.parallel(5, () -> call(user, "POST", "/v1/me/pin/reset/otp", "{}"))) {
            assertThat(response.statusCode()).isEqualTo(202);
        }
        mail.awaitCode(user.email(), 1);
        mail.lastAfterQuietPeriod(user.email());
        assertThat(mail.sentTo(user.email())).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from email_otp where email=? and purpose='PIN_RESET'", Integer.class, user.email())).isEqualTo(1);
    }
}
