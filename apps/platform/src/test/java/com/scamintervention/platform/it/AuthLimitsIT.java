package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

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
 * AC-6 and EC-6 with small limits and short windows, so the real Redis counters can be exercised
 * in seconds. The lockout threshold stays at the production value (5). Redis is flushed before
 * each test so tests do not share counters.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT,
            "app.auth.rate-limit.window=4s",
            "app.auth.rate-limit.register-per-ip=3",
            "app.auth.rate-limit.login-per-ip=8",
            "app.auth.rate-limit.login-per-phone=7",
            "app.auth.rate-limit.refresh-per-user=3",
            "app.auth.lockout.max-failures=5",
            "app.auth.lockout.duration=2s"
        })
@ActiveProfiles("api")
@Import(TestcontainersConfiguration.class)
class AuthLimitsIT {

    private static final AtomicInteger SEQUENCE = new AtomicInteger(4_000_000);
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
            assertThat(register(phone()).statusCode()).isEqualTo(201);
        }
        HttpResponse<String> limited = register(phone());

        assertProblem(limited, 429, "RATE_LIMITED");
        assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 4L);
    }

    @Test
    void loginIsLimitedPerPhoneNumber() {
        String phone = existingUser();
        for (int i = 0; i < 7; i++) {
            assertThat(login(phone, PASSWORD).statusCode()).isEqualTo(200);
        }
        assertProblem(login(phone, PASSWORD), 429, "RATE_LIMITED");
    }

    @Test
    void loginIsLimitedPerIpAcrossNumbers() {
        for (int i = 0; i < 8; i++) {
            assertThat(login(existingUser(), PASSWORD).statusCode()).isEqualTo(200);
        }
        assertProblem(login(existingUser(), PASSWORD), 429, "RATE_LIMITED");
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
        sleep(4_200);
        assertThat(refresh(token).statusCode()).isEqualTo(200);
    }

    // ---- EC-6 ----

    @Test
    void fiveFailuresLockTheNumberEvenForTheRightPasswordUntilTheLockExpires() {
        String phone = existingUser();
        for (int i = 0; i < 5; i++) {
            assertProblem(login(phone, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");
        }

        HttpResponse<String> locked = login(phone, PASSWORD);
        assertProblem(locked, 429, "LOGIN_LOCKED");
        assertThat(Long.parseLong(locked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 2L);

        sleep(2_300);
        assertThat(login(phone, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void anUnregisteredNumberIsLockedExactlyLikeARegisteredOne() {
        String nobody = phone();
        for (int i = 0; i < 5; i++) {
            assertProblem(login(nobody, PASSWORD), 401, "INVALID_CREDENTIALS");
        }
        assertProblem(login(nobody, PASSWORD), 429, "LOGIN_LOCKED");
    }

    @Test
    void aSuccessfulLoginResetsTheFailureCount() {
        String phone = existingUser();
        for (int i = 0; i < 4; i++) {
            assertProblem(login(phone, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");
        }
        assertThat(login(phone, PASSWORD).statusCode()).isEqualTo(200);
        // Without the reset this would be the 5th consecutive failure and lock the number.
        assertProblem(login(phone, "wrong-pass-1"), 401, "INVALID_CREDENTIALS");

        assertThat(login(phone, PASSWORD).statusCode()).as("1 failure after the reset, not 5").isEqualTo(200);
    }

    // ---- helpers ----

    private String phone() {
        return "091" + String.format("%07d", SEQUENCE.incrementAndGet());
    }

    /** Seeds an account directly, so per-IP registration limits do not interfere. */
    private String existingUser() {
        String local = phone();
        users.save(new UserEntity(UUID.randomUUID(), "+84" + local.substring(1), passwords.encode(PASSWORD), "Seeded",
                Role.USER, 0, Instant.now()));
        return local;
    }

    private HttpResponse<String> register(String phone) {
        return Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"A\"}"));
    }

    private HttpResponse<String> login(String phone, String password) {
        return Http.send(Http.postJson(port, "/v1/auth/login",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}"));
    }

    private HttpResponse<String> refresh(String token) {
        return Http.send(Http.postJson(port, "/v1/auth/refresh", "{\"refreshToken\":\"" + token + "\"}"));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
