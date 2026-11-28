package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Rate limits (P4c AC-6) and the login lockout with small limits and short windows, so the real
 * Redis counters can be exercised in seconds. The lockout threshold stays at the production value
 * (5). Redis is flushed before each test so tests do not share counters.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT,
            TestProperties.GOOGLE_WEB_CLIENT_ID, TestProperties.MAIL_PROVIDER,
            // 8 s: four BCrypt registrations must fit in one window even when the machine is busy.
            "app.auth.rate-limit.window=8s",
            "app.auth.rate-limit.register-per-ip=3",
            "app.auth.rate-limit.login-per-ip=8",
            "app.auth.rate-limit.login-per-email=7",
            "app.auth.rate-limit.refresh-per-user=3",
            "app.auth.rate-limit.otp-per-ip=4",
            "app.auth.rate-limit.otp-per-email=2",
            "app.auth.rate-limit.otp-email-window=4s",
            "app.auth.rate-limit.reset-per-ip=3",
            "app.auth.rate-limit.google-per-ip=3",
            "app.auth.rate-limit.lookup-per-user=3",
            "app.auth.rate-limit.payee-create-per-user=2",
            "app.auth.lockout.max-failures=5",
            "app.auth.lockout.duration=2s"
        })
@ActiveProfiles("api")
@Import({TestcontainersConfiguration.class, CapturingMailSender.class})
class AuthLimitsIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    UserRepository users;

    @Autowired
    PasswordEncoder passwords;

    @BeforeEach
    void freshCounters() {
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
    }

    // ---- AC-6 ----

    @Test
    void registrationIsLimitedPerIp() {
        for (int i = 0; i < 3; i++) {
            assertThat(register(AuthFlowIT.newEmail()).statusCode()).isEqualTo(201);
        }
        HttpResponse<String> limited = register(AuthFlowIT.newEmail());

        assertProblem(limited, 429, "RATE_LIMITED");
        assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 8L);
    }

    @Test
    void loginIsLimitedPerEmail() {
        String email = existingUser();
        for (int i = 0; i < 7; i++) {
            assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
        }
        assertProblem(login(email.toUpperCase(java.util.Locale.ROOT), PASSWORD), 429, "RATE_LIMITED");
    }

    @Test
    void loginIsLimitedPerIpAcrossEmails() {
        // Users first: creating one costs a BCrypt hash, and nine of them inside the loop could
        // outlast the 4 s window on a busy machine, resetting the counter before the 9th login.
        java.util.List<String> emails = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            emails.add(existingUser());
        }
        for (int i = 0; i < 8; i++) {
            assertThat(login(emails.get(i), PASSWORD).statusCode()).isEqualTo(200);
        }
        assertProblem(login(emails.get(8), PASSWORD), 429, "RATE_LIMITED");
    }

    @Test
    void refreshIsLimitedPerUser() {
        String token = JsonPath.read(login(existingUser(), PASSWORD).body(), "$.refreshToken");
        for (int i = 0; i < 3; i++) {
            HttpResponse<String> refreshed = refresh(token);
            assertThat(refreshed.statusCode()).isEqualTo(200);
            token = JsonPath.read(refreshed.body(), "$.refreshToken");
        }
        HttpResponse<String> limited = refresh(token);

        assertProblem(limited, 429, "RATE_LIMITED");
        // Being rate limited does not burn the session: the same token works once the window passes.
        sleep(8_200);
        assertThat(refresh(token).statusCode()).isEqualTo(200);
    }

    @Test
    void otpRequestsAreLimitedPerEmailAndPerIp() {
        String email = AuthFlowIT.newEmail();
        for (int i = 0; i < 2; i++) {
            assertThat(otp(email).statusCode()).isEqualTo(202);
        }
        assertProblem(otp(email), 429, "RATE_LIMITED");

        // 3 requests so far from this IP (the third was refused by the per-email limit); one more passes.
        assertThat(otp(AuthFlowIT.newEmail()).statusCode()).isEqualTo(202);
        HttpResponse<String> perIp = otp(AuthFlowIT.newEmail());
        assertProblem(perIp, 429, "RATE_LIMITED");
        assertThat(perIp.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void passwordResetIsLimitedPerIp() {
        for (int i = 0; i < 3; i++) {
            assertProblem(reset(AuthFlowIT.newEmail()), 400, "OTP_INVALID");
        }
        assertProblem(reset(AuthFlowIT.newEmail()), 429, "RATE_LIMITED");
    }

    @Test
    void googleSignInIsLimitedPerIp() {
        for (int i = 0; i < 3; i++) {
            assertThat(googleStart().statusCode()).isEqualTo(200);
        }
        assertProblem(googleStart(), 429, "RATE_LIMITED");
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/google",
                "{\"challengeId\":\"" + UUID.randomUUID() + "\",\"idToken\":\"x.y.z\"}")), 429, "RATE_LIMITED");
    }

    @Test
    void lookupAndAddingPayeesAreLimitedPerUser() {
        HttpResponse<String> registered = register(AuthFlowIT.newEmail());
        String access = JsonPath.read(registered.body(), "$.accessToken");
        for (int i = 0; i < 3; i++) {
            assertProblem(Http.send(Http.bearer(Http.get(port, "/v1/accounts/lookup?q=" + AuthFlowIT.newUsername()), access)),
                    404, "ACCOUNT_NOT_FOUND");
        }
        HttpResponse<String> limited = Http.send(Http.bearer(Http.get(port, "/v1/accounts/lookup?q=someone"), access));
        assertProblem(limited, 429, "RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();

        for (int i = 0; i < 2; i++) {
            assertProblem(Http.send(Http.authedPostJson(port, access, "/v1/payees",
                    "{\"recipient\":\"" + AuthFlowIT.newUsername() + "\"}")), 404, "ACCOUNT_NOT_FOUND");
        }
        assertProblem(Http.send(Http.authedPostJson(port, access, "/v1/payees", "{\"recipient\":\"someone\"}")),
                429, "RATE_LIMITED");
    }

    // ---- lockout ----

    @Test
    void fiveFailuresLockTheEmailEvenForTheRightPasswordUntilTheLockExpires() {
        String email = existingUser();
        for (int i = 0; i < 5; i++) {
            assertProblem(login(email, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");
        }

        HttpResponse<String> locked = login(email, PASSWORD);
        assertProblem(locked, 429, "LOGIN_LOCKED");
        assertThat(Long.parseLong(locked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 2L);

        sleep(2_300);
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void anUnregisteredEmailIsLockedExactlyLikeARegisteredOne() {
        String nobody = AuthFlowIT.newEmail();
        for (int i = 0; i < 5; i++) {
            assertProblem(login(nobody, PASSWORD), 401, "INVALID_CREDENTIALS");
        }
        assertProblem(login(nobody, PASSWORD), 429, "LOGIN_LOCKED");
    }

    @Test
    void aSuccessfulLoginResetsTheFailureCount() {
        String email = existingUser();
        for (int i = 0; i < 4; i++) {
            assertProblem(login(email, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");
        }
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
        // Without the reset this would be the 5th consecutive failure and lock the email.
        assertProblem(login(email, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");

        assertThat(login(email, PASSWORD).statusCode()).as("1 failure after the reset, not 5").isEqualTo(200);
    }

    // ---- helpers ----

    /** Seeds an account directly, so per-IP registration limits do not interfere. */
    private String existingUser() {
        String email = AuthFlowIT.newEmail();
        users.save(UserEntity.withPassword(email, AuthFlowIT.newUsername(), AuthFlowIT.newAccountNumber(),
                passwords.encode(PASSWORD), Role.USER, 0, Instant.now()));
        return email;
    }

    private HttpResponse<String> register(String email) {
        return Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"username\":\""
                        + AuthFlowIT.newUsername() + "\"}"));
    }

    private HttpResponse<String> login(String email, String password) {
        return Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(email, password)));
    }

    private HttpResponse<String> refresh(String token) {
        return Http.send(Http.postJson(port, "/v1/auth/refresh", AuthFlowIT.refresh(token)));
    }

    private HttpResponse<String> otp(String email) {
        return Http.send(Http.postJson(port, "/v1/auth/password/otp", "{\"email\":\"" + email + "\"}"));
    }

    private HttpResponse<String> reset(String email) {
        return Http.send(Http.postJson(port, "/v1/auth/password/reset",
                "{\"email\":\"" + email + "\",\"otp\":\"123456\",\"newPassword\":\"matkhau-moi-1\"}"));
    }

    private HttpResponse<String> googleStart() {
        return Http.send(Http.postJson(port, "/v1/auth/google/start", "{}"));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
