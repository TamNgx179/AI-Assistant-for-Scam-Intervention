package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P4c forgotten password over real HTTP against PostgreSQL and Redis: the code request answers the
 * same for every email, codes are single-use, short-lived and limited, and a reset proves the
 * address, ends every session and replaces the password.
 */
@ApiIntegrationTest
class PasswordResetIT {

    private static final String PASSWORD = "matkhau2024";
    private static final String NEW_PASSWORD = "matkhau-moi-2025";

    @LocalServerPort
    int port;

    @Autowired
    CapturingMailSender mail;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    // ---- AC-3 ----

    @Test
    void resetWithTheMailedCodeReplacesThePasswordAndEndsEverySession() {
        String email = AuthFlowIT.newEmail();
        String firstRefresh = JsonPath.read(register(email).body(), "$.refreshToken");
        String secondRefresh = JsonPath.read(post("/v1/auth/login", AuthFlowIT.login(email, PASSWORD)).body(), "$.refreshToken");

        assertThat(requestOtp(email.toUpperCase(java.util.Locale.ROOT)).statusCode()).isEqualTo(202);
        String code = mail.awaitCode(email, 1);
        assertThat(mail.sentTo(email).get(0).subject()).contains("Fraud Detection");
        assertThat(jdbc.queryForObject("select code_hash from email_otp where email = ?", String.class, email))
                .as("only a hash is stored").matches("[0-9a-f]{64}").doesNotContain(code);

        HttpResponse<String> reset = reset(email, code, NEW_PASSWORD);

        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(204);
        assertThat(post("/v1/auth/login", AuthFlowIT.login(email, NEW_PASSWORD)).statusCode()).isEqualTo(200);
        assertProblem(post("/v1/auth/login", AuthFlowIT.login(email, PASSWORD)), 401, "INVALID_CREDENTIALS");
        for (String old : List.of(firstRefresh, secondRefresh)) {
            // Ended on purpose by the owner: invalid, not reported as theft.
            assertProblem(post("/v1/auth/refresh", AuthFlowIT.refresh(old)), 401, "INVALID_REFRESH_TOKEN");
        }
        assertThat(jdbc.queryForObject("select email_verified_at is not null from app_user where email = ?", Boolean.class, email))
                .as("the code proved the address").isTrue();
    }

    // ---- EC-3 ----

    @Test
    void theAnswerIsIdenticalForUnknownEmailsAndOnlyRealAccountsGetMail() {
        String known = AuthFlowIT.newEmail();
        register(known);
        String unknown = AuthFlowIT.newEmail();

        HttpResponse<String> forKnown = requestOtp(known);
        HttpResponse<String> forUnknown = requestOtp(unknown);

        assertThat(forKnown.statusCode()).isEqualTo(202);
        assertThat(forUnknown.statusCode()).isEqualTo(202);
        assertThat(forUnknown.body()).isEqualTo(forKnown.body());
        mail.awaitCode(known, 1);
        assertThat(mail.lastAfterQuietPeriod(unknown)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from email_otp where email = ?", Integer.class, unknown)).isZero();
    }

    @Test
    void anInvalidEmailIsAValidationErrorNotASilentAccept() {
        HttpResponse<String> response = requestOtp("not-an-email");

        assertProblem(response, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='email')].code")).containsExactly("EMAIL_INVALID");
    }

    // ---- EC-4 ----

    @Test
    void fiveWrongGuessesBurnTheCodeEvenForTheRightCodeAfterwards() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 5; i++) {
            assertProblem(reset(email, wrong, NEW_PASSWORD), 400, "OTP_INVALID");
        }

        assertProblem(reset(email, code, NEW_PASSWORD), 400, "OTP_INVALID");
        assertThat(post("/v1/auth/login", AuthFlowIT.login(email, PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Test
    void anExpiredCodeIsRefused() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);
        assertThat(jdbc.update("update email_otp set expires_at = now() - interval '1 second' where email = ?", email)).isOne();

        assertProblem(reset(email, code, NEW_PASSWORD), 400, "OTP_INVALID");
    }

    // ---- P7: check the code before asking for the new password ----

    @Test
    void verifyingTheRightCodeDoesNotUseItUp() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);

        assertThat(verify(email, code).statusCode()).isEqualTo(204);
        assertThat(verify(email, code).statusCode()).as("still valid").isEqualTo(204);

        assertThat(reset(email, code, NEW_PASSWORD).statusCode()).isEqualTo(204);
        assertProblem(verify(email, code), 400, "OTP_INVALID");
    }

    @Test
    void wrongCodesWhileVerifyingCountTowardsTheAttemptLimit() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 5; i++) {
            assertProblem(verify(email, wrong), 400, "OTP_INVALID");
        }

        assertProblem(verify(email, code), 400, "OTP_INVALID");
        assertProblem(reset(email, code, NEW_PASSWORD), 400, "OTP_INVALID");
        assertProblem(verify(AuthFlowIT.newEmail(), "123456"), 400, "OTP_INVALID");
        assertProblem(post("/v1/auth/password/otp/verify", "{\"email\":\"" + email + "\",\"otp\":\"12a456\"}"),
                400, "VALIDATION_FAILED");
    }

    @Test
    void aCodeWorksOnlyOnce() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);

        assertThat(reset(email, code, NEW_PASSWORD).statusCode()).isEqualTo(204);
        assertProblem(reset(email, code, "matkhau-khac-3"), 400, "OTP_INVALID");
        assertThat(post("/v1/auth/login", AuthFlowIT.login(email, NEW_PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Test
    void aCodeForOneEmailDoesNotResetAnother() {
        String owner = AuthFlowIT.newEmail();
        String victim = AuthFlowIT.newEmail();
        register(owner);
        register(victim);
        requestOtp(owner);
        requestOtp(victim);
        String ownersCode = mail.awaitCode(owner, 1);
        String victimsCode = mail.awaitCode(victim, 1);
        // The codes are random; in the one-in-a-million case they collide the check means nothing.
        org.junit.jupiter.api.Assumptions.assumeFalse(ownersCode.equals(victimsCode));

        assertProblem(reset(victim, ownersCode, NEW_PASSWORD), 400, "OTP_INVALID");
    }

    // ---- EC-5 ----

    @Test
    void aSecondRequestWithinTheCooldownSendsNothingAndKeepsTheFirstCode() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String first = mail.awaitCode(email, 1);

        assertThat(requestOtp(email).statusCode()).isEqualTo(202);

        mail.lastAfterQuietPeriod(email);
        assertThat(mail.sentTo(email)).hasSize(1);
        assertThat(reset(email, first, NEW_PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void aNewCodeRetiresTheOldOneAndTheDailyCapStopsSending() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String first = mail.awaitCode(email, 1);
        jdbc.update("update email_otp set created_at = created_at - interval '2 minutes' where email = ?", email);

        requestOtp(email);
        String second = mail.awaitCode(email, 2);
        if (!second.equals(first)) {
            assertProblem(reset(email, first, NEW_PASSWORD), 400, "OTP_INVALID");
        }

        // Pretend 10 codes were already sent today (all older than the cooldown).
        for (int i = 0; i < 8; i++) {
            jdbc.update("insert into email_otp (id, email, purpose, code_hash, expires_at, consumed_at, created_at)"
                    + " values (gen_random_uuid(), ?, 'RESET', repeat('a', 64), now(), now(), now() - interval '5 minutes')", email);
        }
        jdbc.update("update email_otp set created_at = now() - interval '5 minutes' where email = ?", email);
        requestOtp(email);
        mail.lastAfterQuietPeriod(email);
        assertThat(mail.sentTo(email)).as("daily cap of 10 reached").hasSize(2);
    }

    // ---- EC-6 ----

    @Test
    void aWeakNewPasswordIsRejectedBeforeTheCodeIsSpent() {
        String email = AuthFlowIT.newEmail();
        register(email);
        requestOtp(email);
        String code = mail.awaitCode(email, 1);

        HttpResponse<String> weak = reset(email, code, "short1");

        assertProblem(weak, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(weak.body(), "$.errors[?(@.field=='newPassword')].code"))
                .containsExactly("PASSWORD_TOO_SHORT");
        assertThat(reset(email, code, NEW_PASSWORD).statusCode()).as("code still unused").isEqualTo(204);
    }

    @Test
    void aMalformedCodeIsAValidationError() {
        HttpResponse<String> response = reset(AuthFlowIT.newEmail(), "12a456", NEW_PASSWORD);

        assertProblem(response, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='otp')].code")).containsExactly("OTP_INVALID");
    }

    // ---- EC-7 ----

    @Test
    void aGoogleOnlyAccountCanAddAPasswordThroughReset() {
        String email = AuthFlowIT.newEmail();
        users.save(UserEntity.withGoogle(email, "google-only-" + email, AuthFlowIT.newAccountNumber(), "Google User", 0,
                Instant.now()));

        assertProblem(post("/v1/auth/login", AuthFlowIT.login(email, PASSWORD)), 401, "INVALID_CREDENTIALS");
        requestOtp(email);
        String code = mail.awaitCode(email, 1);
        assertThat(reset(email, code, NEW_PASSWORD).statusCode()).isEqualTo(204);

        HttpResponse<String> login = post("/v1/auth/login", AuthFlowIT.login(email, NEW_PASSWORD));
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select google_sub from app_user where email = ?", String.class, email))
                .as("the Google link stays").isEqualTo("google-only-" + email);
    }

    @Test
    void aResetLiftsTheLoginLock() {
        String email = AuthFlowIT.newEmail();
        register(email);
        for (int i = 0; i < 5; i++) {
            post("/v1/auth/login", AuthFlowIT.login(email, "wrong-pass-1"));
        }
        assertProblem(post("/v1/auth/login", AuthFlowIT.login(email, "wrong-pass-1")), 429, "LOGIN_LOCKED");

        requestOtp(email);
        assertThat(reset(email, mail.awaitCode(email, 1), NEW_PASSWORD).statusCode()).isEqualTo(204);

        assertThat(post("/v1/auth/login", AuthFlowIT.login(email, NEW_PASSWORD)).statusCode()).isEqualTo(200);
    }

    // ---- helpers ----

    private HttpResponse<String> register(String email) {
        HttpResponse<String> response = post("/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"A\",\"username\":\""
                        + AuthFlowIT.newUsername() + "\"}");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return response;
    }

    private HttpResponse<String> requestOtp(String email) {
        return post("/v1/auth/password/otp", "{\"email\":\"" + email + "\"}");
    }

    private HttpResponse<String> verify(String email, String otp) {
        return post("/v1/auth/password/otp/verify", "{\"email\":\"" + email + "\",\"otp\":\"" + otp + "\"}");
    }

    private HttpResponse<String> reset(String email, String otp, String newPassword) {
        return post("/v1/auth/password/reset",
                "{\"email\":\"" + email + "\",\"otp\":\"" + otp + "\",\"newPassword\":\"" + newPassword + "\"}");
    }

    private HttpResponse<String> post(String path, String json) {
        return Http.send(Http.postJson(port, path, json));
    }
}
