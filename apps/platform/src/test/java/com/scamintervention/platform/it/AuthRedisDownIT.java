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
 * EC-9: Redis is not the source of truth. With nothing listening on the Redis port, sign-up,
 * login and refresh still work (rate limits and lockout are skipped and logged as degraded).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT,
            "spring.data.redis.host=127.0.0.1"
        })
@ActiveProfiles("api")
@Import(AuthRedisDownIT.PostgresAndRabbitOnly.class)
@ExtendWith(OutputCaptureExtension.class)
class AuthRedisDownIT {

    @LocalServerPort
    int port;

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
        String phone = "0935" + String.format("%06d", (int) (System.nanoTime() % 1_000_000));
        String credentials = "{\"phone\":\"" + phone + "\",\"password\":\"matkhau2024\"";

        HttpResponse<String> registered = Http.send(Http.postJson(port, "/v1/auth/register",
                credentials + ",\"displayName\":\"Offline\"}"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);

        HttpResponse<String> loggedIn = Http.send(Http.postJson(port, "/v1/auth/login", credentials + "}"));
        assertThat(loggedIn.statusCode()).isEqualTo(200);

        String refreshToken = JsonPath.read(loggedIn.body(), "$.refreshToken");
        HttpResponse<String> refreshed = Http.send(Http.postJson(port, "/v1/auth/refresh",
                "{\"refreshToken\":\"" + refreshToken + "\"}"));
        assertThat(refreshed.statusCode()).isEqualTo(200);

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
