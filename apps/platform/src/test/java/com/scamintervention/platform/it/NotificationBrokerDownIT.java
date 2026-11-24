package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * P6 EC-13: with nothing listening on the RabbitMQ port, a password reset still succeeds and the
 * lost notice is logged as {@code notification_publish_failed}; the request does not hang.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT, TestProperties.RELAXED_REGISTER,
            TestProperties.RELAXED_OTP_IP, TestProperties.RELAXED_OTP_EMAIL, TestProperties.RELAXED_RESET,
            TestProperties.GOOGLE_WEB_CLIENT_ID, TestProperties.MAIL_PROVIDER,
            "spring.rabbitmq.host=127.0.0.1"
        })
// A one-off context: close it (and its containers) after this class instead of keeping it cached.
@DirtiesContext
@ActiveProfiles("api")
@Import({NotificationBrokerDownIT.PostgresAndRedisOnly.class, CapturingMailSender.class})
@ExtendWith(OutputCaptureExtension.class)
class NotificationBrokerDownIT {

    @LocalServerPort
    int port;

    @Autowired
    CapturingMailSender mail;

    @DynamicPropertySource
    static void rabbitPortWithNothingListening(DynamicPropertyRegistry registry) throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        int port = closed;
        registry.add("spring.rabbitmq.port", () -> port);
    }

    @Test
    void passwordResetSucceedsAndTheLostNoticeIsLogged(CapturedOutput output) {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> registered = Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"matkhau2024\",\"displayName\":\"Offline\",\"username\":\""
                        + AuthFlowIT.newUsername() + "\"}"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        Http.send(Http.postJson(port, "/v1/auth/password/otp", "{\"email\":\"" + email + "\"}"));
        String code = mail.awaitCode(email, 1);

        long started = System.nanoTime();
        HttpResponse<String> reset = Http.send(Http.postJson(port, "/v1/auth/password/reset",
                "{\"email\":\"" + email + "\",\"otp\":\"" + code + "\",\"newPassword\":\"matkhau-moi-1\"}"));
        long millis = (System.nanoTime() - started) / 1_000_000;

        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(204);
        assertThat(millis).as("bounded by the 2 s connection timeout").isLessThan(5_000);
        assertThat(output).contains("notification_publish_failed").contains("type=SECURITY_PASSWORD_CHANGED");
    }

    /** The usual containers minus RabbitMQ. */
    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresAndRedisOnly {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES);
        }

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>(TestcontainersConfiguration.REDIS).withExposedPorts(6379);
        }
    }
}
