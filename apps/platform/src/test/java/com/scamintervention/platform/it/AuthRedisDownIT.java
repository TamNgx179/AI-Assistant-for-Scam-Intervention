package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * P4c EC-12: Redis is not the source of truth. With nothing listening on the Redis port, sign-up,
 * login, refresh, the password-reset OTP and Google start still work (rate limits and lockout are skipped and logged as degraded).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT,
            TestProperties.GOOGLE_WEB_CLIENT_ID, TestProperties.MAIL_PROVIDER,
            "spring.data.redis.host=127.0.0.1"
        })
@ActiveProfiles("api")
@Import({AuthRedisDownIT.PostgresAndRabbitOnly.class, CapturingMailSender.class})
@ExtendWith(OutputCaptureExtension.class)
class AuthRedisDownIT {

    @LocalServerPort
    int port;

    @org.springframework.beans.factory.annotation.Autowired
    CapturingMailSender mail;

    @DynamicPropertySource
    static void redisPortWithNothingListening(DynamicPropertyRegistry registry) throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        int port = closed;
        registry.add("spring.data.redis.port", () -> port);
    }

    @Test
    void signUpLoginAndRefreshWorkWithoutRedis(CapturedOutput output) {
        String email = AuthFlowIT.newEmail();
        String credentials = "{\"email\":\"" + email + "\",\"password\":\"matkhau2024\"";

        HttpResponse<String> registered = Http.send(Http.postJson(port, "/v1/auth/register",
                credentials + ",\"displayName\":\"Offline\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);

        HttpResponse<String> loggedIn = Http.send(Http.postJson(port, "/v1/auth/login", credentials + "}"));
        assertThat(loggedIn.statusCode()).isEqualTo(200);

        String refreshToken = JsonPath.read(loggedIn.body(), "$.refreshToken");
        HttpResponse<String> refreshed = Http.send(Http.postJson(port, "/v1/auth/refresh",
                "{\"refreshToken\":\"" + refreshToken + "\"}"));
        assertThat(refreshed.statusCode()).isEqualTo(200);

        assertThat(Http.send(Http.postJson(port, "/v1/auth/password/otp", "{\"email\":\"" + email + "\"}")).statusCode())
                .isEqualTo(202);
        String code = mail.awaitCode(email, 1);
        HttpResponse<String> reset = Http.send(Http.postJson(port, "/v1/auth/password/reset",
                "{\"email\":\"" + email + "\",\"otp\":\"" + code + "\",\"newPassword\":\"matkhau-moi-1\"}"));
        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(204);

        assertThat(Http.send(Http.postJson(port, "/v1/auth/google/start", "{}")).statusCode()).isEqualTo(200);

        assertThat(output).contains("redis_degraded feature=rate_limit").contains("redis_degraded feature=login_lockout");
    }

    /** The usual containers minus Redis. */
    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresAndRabbitOnly {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES);
        }

        @Bean
        @ServiceConnection
        RabbitMQContainer rabbitmq() {
            return new RabbitMQContainer(TestcontainersConfiguration.RABBITMQ);
        }
    }
}
