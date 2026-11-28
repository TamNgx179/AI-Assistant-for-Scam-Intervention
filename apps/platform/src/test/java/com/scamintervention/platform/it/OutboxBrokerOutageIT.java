package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.OutboxIT.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.messaging.RabbitTopology;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * P11 done criterion (AC-2, EC-1): the RabbitMQ container is really stopped while users cause
 * notifications, then started again on the same port. Requests stay fast, the events wait in the
 * outbox with growing attempts, and after the restart every one of them reaches the queue.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT, TestProperties.RELAXED_REGISTER,
            TestProperties.GOOGLE_WEB_CLIENT_ID, TestProperties.MAIL_PROVIDER,
            "app.push.test-per-user=1000",
            // Short backoff so the test does not wait a minute for the next attempt after the restart.
            "app.outbox.initial-backoff=200ms",
            "app.outbox.max-backoff=2s"
        })
@DirtiesContext
@ActiveProfiles("api")
@Import(NotificationBrokerDownIT.PostgresAndRedisOnly.class)
class OutboxBrokerOutageIT {

    private static final int AMQP_PORT = freePort();
    /** Fixed host port, so the restarted broker is reachable where the api already looks for it. */
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(TestcontainersConfiguration.RABBITMQ)
            // Only AMQP is published (on the fixed port), so only that port is waited for.
            .withExposedPorts(5672)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                    new PortBinding(Ports.Binding.bindPort(AMQP_PORT), new ExposedPort(5672))));

    static {
        BROKER.start();
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    com.scamintervention.platform.features.transfer.TransferMaintenance maintenance;

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
        registry.add("spring.rabbitmq.port", () -> AMQP_PORT);
        registry.add("spring.rabbitmq.username", BROKER::getAdminUsername);
        registry.add("spring.rabbitmq.password", BROKER::getAdminPassword);
    }

    @AfterAll
    static void stopBroker() {
        BROKER.stop();
    }

    @Test
    void noticesCausedWhileTheBrokerIsDownAreAllDeliveredAfterItComesBack() {
        String access = register();
        // Broker up: the first notice goes straight out.
        String first = sendTest(access);
        awaitTrue(() -> "SENT".equals(status(first)), Duration.ofSeconds(15), "first notice SENT");

        String containerId = BROKER.getContainerId();
        BROKER.getDockerClient().stopContainerCmd(containerId).exec();

        List<String> queued = new ArrayList<>();
        long slowest = 0;
        for (int i = 0; i < 20; i++) {
            long started = System.nanoTime();
            queued.add(sendTest(access));
            slowest = Math.max(slowest, (System.nanoTime() - started) / 1_000_000);
        }
        assertThat(slowest).as("requests never wait for the broker (ms)").isLessThan(1_500);
        awaitTrue(() -> pendingWithAttempts(queued) == 20, Duration.ofSeconds(30), "20 PENDING with failed attempts");

        var fixture = new WorkerFixtures(jdbc);
        var now = java.time.Instant.now();
        var expired = fixture.transfer("HELD", now.minusSeconds(1000), now.minusSeconds(1), 2);
        assertThat(maintenance.expire(expired, now)).isTrue();
        String workerEvent = jdbc.queryForObject("select event_id::text from outbox_event where type='transfer.cancelled' "
                + "and payload->>'transferId'=?", String.class, expired.toString());
        assertThat(status(workerEvent)).isEqualTo("PENDING");
        assertThat(fixture.count("select count(*) from ledger_entry where transfer_id=?",expired)).isZero();

        BROKER.getDockerClient().startContainerCmd(containerId).exec();

        awaitTrue(() -> sentCount(queued) == 20, Duration.ofSeconds(120), "all 20 SENT after the restart");
        awaitTrue(() -> "SENT".equals(status(workerEvent)), Duration.ofSeconds(30), "worker expiry event SENT after restart");
        Message expiryMessage = rabbit.receive(RabbitTopology.READ_MODEL_QUEUE, 5000);
        assertThat(expiryMessage).isNotNull();
        // Closing the intervention is another valid event committed before transfer.cancelled.
        while (!workerEvent.equals(expiryMessage.getMessageProperties().getMessageId())) {
            expiryMessage = rabbit.receive(RabbitTopology.READ_MODEL_QUEUE, 5000);
            assertThat(expiryMessage).isNotNull();
        }
        assertThat(expiryMessage.getMessageProperties().getMessageId()).isEqualTo(workerEvent);
        Set<String> delivered = new HashSet<>();
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        // The queue also holds the notice sent before the outage, so read until every queued id arrived.
        while (!delivered.containsAll(queued) && System.nanoTime() < end) {
            Message message = rabbit.receive(RabbitTopology.NOTIFICATIONS_QUEUE, 1000);
            if (message != null) {
                delivered.add(message.getMessageProperties().getMessageId());
            }
        }
        assertThat(delivered).containsAll(queued);
    }

    private String register() {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\""
                + AuthFlowIT.newEmail() + "\",\"password\":\"matkhau2024\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.accessToken");
    }

    /** Sends a test notice and returns its outbox event id. */
    private String sendTest(String access) {
        Long before = jdbc.queryForObject("select coalesce(max(id), 0) from outbox_event", Long.class);
        HttpResponse<String> response = Http.send(Http.authedPostJson(port, access, "/v1/devices/test", "{}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        return jdbc.queryForObject("select event_id::text from outbox_event where id > ? and type = 'TEST' order by id limit 1",
                String.class, before);
    }

    private String status(String eventId) {
        return jdbc.queryForObject("select status from outbox_event where event_id = ?::uuid", String.class, eventId);
    }

    private int pendingWithAttempts(List<String> ids) {
        return jdbc.queryForObject("select count(*) from outbox_event where status = 'PENDING' and attempts > 0 "
                + "and event_id::text = any(?)", Integer.class, (Object) ids.toArray(new String[0]));
    }

    private int sentCount(List<String> ids) {
        return jdbc.queryForObject("select count(*) from outbox_event where status = 'SENT' and event_id::text = any(?)",
                Integer.class, (Object) ids.toArray(new String[0]));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
