package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.featureflag.FeatureFlagsTestAccess;
import com.scamintervention.platform.features.notification.NotificationType;
import com.scamintervention.platform.features.notification.PushSender;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * P6 worker: real RabbitMQ (topology declared in code), PostgreSQL and Redis; only the FCM
 * boundary is replaced by a scripted PushSender. Retry delays are shortened to milliseconds.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET,
            // The worker never migrates in production; here the empty container needs the schema.
            "spring.flyway.enabled=true",
            "app.push.retry-initial-delay=10ms",
            "app.push.max-retry-after=50ms"
        })
// A one-off context: close it (and its containers) after this class instead of keeping it cached.
@DirtiesContext
@ActiveProfiles("worker")
@Import({TestcontainersConfiguration.class, NotificationWorkerIT.ScriptedPushSender.class})
class NotificationWorkerIT {

    private static final String EXCHANGE = "transfer.events";
    private static final String DLQ = "worker.notifications.dlq";

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ScriptedPushSender push;

    @Autowired
    FeatureFlags flags;

    // ---- AC-3 / AC-4 (worker side) ----

    @Test
    void aSecurityNoticeReachesEveryDeviceOfTheUserInVietnamese() {
        UUID user = newUser();
        String phone = device(user);
        String tablet = device(user);
        UUID event = publish(user, "SECURITY_PASSWORD_CHANGED");

        List<ScriptedPushSender.Sent> sent = push.awaitSends(event, 2);

        assertThat(sent).extracting(ScriptedPushSender.Sent::token).containsExactlyInAnyOrder(phone, tablet);
        assertThat(sent.get(0).push().title()).isEqualTo("Mật khẩu đã được đổi");
        assertThat(sent.get(0).push().body()).contains("Nếu không phải bạn");
        assertThat(sent.get(0).push().type()).isEqualTo(NotificationType.SECURITY_PASSWORD_CHANGED);
    }

    @Test
    void theTestNoticeIsSent() {
        UUID user = newUser();
        String token = device(user);
        UUID event = publish(user, "TEST");

        assertThat(push.awaitSends(event, 1)).extracting(ScriptedPushSender.Sent::token).containsExactly(token);
        assertThat(push.sendsFor(event).get(0).push().title()).isEqualTo("Thông báo thử");
    }

    // ---- AC-5 / EC-6 ----

    @Test
    void anUnregisteredTokenIsDeletedAndTheOtherDeviceStillGetsTheNotice() {
        UUID user = newUser();
        String dead = device(user);
        String alive = device(user);
        push.script(dead, new PushSender.PushResult.InvalidToken("UNREGISTERED"));

        UUID event = publish(user, "TEST");

        push.awaitSends(event, 2);
        awaitTrue(() -> tokens(user).equals(List.of(alive)), "dead token deleted");
        assertThat(dlqFor(event, Duration.ofMillis(500))).isEmpty();
    }

    // ---- AC-5 / EC-7 ----

    @Test
    void aFailureThatPersistsIsRetriedThreeTimesThenDeadLetteredAndTheTokenIsKept() {
        UUID user = newUser();
        String token = device(user);
        push.script(token, retryable(), retryable(), retryable(), retryable(), retryable());

        UUID event = publish(user, "TEST");

        assertThat(dlqFor(event, Duration.ofSeconds(10))).as("dead-lettered").isPresent();
        assertThat(push.sendsFor(event)).as("1 try + 3 retries").hasSize(4);
        assertThat(tokens(user)).containsExactly(token);
    }

    // ---- EC-8 ----

    @Test
    void aSingleTemporaryFailureIsRetriedAndDelivered() {
        UUID user = newUser();
        String token = device(user);
        push.script(token, retryable());

        UUID event = publish(user, "TEST");

        assertThat(push.awaitSends(event, 2)).hasSize(2);
        assertThat(push.results(event)).last().isInstanceOf(PushSender.PushResult.Sent.class);
        assertThat(dlqFor(event, Duration.ofMillis(500))).isEmpty();
    }

    // ---- EC-9 ----

    @Test
    void theSameEventDeliveredTwiceIsPushedOnce() {
        UUID user = newUser();
        device(user);
        UUID event = UUID.randomUUID();

        publish(event, user, "TEST");
        push.awaitSends(event, 1);
        publish(event, user, "TEST");

        pause(700);
        assertThat(push.sendsFor(event)).hasSize(1);
    }

    // ---- EC-11 ----

    @Test
    void malformedAndUnknownMessagesAreDeadLetteredAndTheNextOneIsStillHandled() {
        String marker = "broken-" + UUID.randomUUID();
        rabbit.send(EXCHANGE, "notification.test", MessageBuilder.withBody(("{not json " + marker).getBytes(StandardCharsets.UTF_8)).build());
        UUID user = newUser();
        device(user);
        UUID unknown = UUID.randomUUID();
        publish(unknown, user, "LOTTERY_WIN");

        assertThat(dlqMatching(body -> body.contains(marker), Duration.ofSeconds(5))).as("malformed").isPresent();
        assertThat(dlqFor(unknown, Duration.ofSeconds(5))).as("unknown type").isPresent();
        assertThat(push.sendsFor(unknown)).isEmpty();

        UUID next = publish(user, "TEST");
        assertThat(push.awaitSends(next, 1)).hasSize(1);
    }

    // ---- D-5: config error ----

    @Test
    void aConfigurationErrorDeadLettersWithoutRetryingOrDeletingTheToken() {
        UUID user = newUser();
        String token = device(user);
        push.script(token, new PushSender.PushResult.ConfigError("SENDER_ID_MISMATCH"));

        UUID event = publish(user, "TEST");

        assertThat(dlqFor(event, Duration.ofSeconds(5))).isPresent();
        assertThat(push.sendsFor(event)).hasSize(1);
        assertThat(tokens(user)).containsExactly(token);
    }

    // ---- NC-2 ----

    @Test
    void aUserWithoutDevicesIsAcknowledgedQuietly() {
        UUID event = publish(newUser(), "TEST");
        assertThat(dlqFor(event, Duration.ofSeconds(1))).isEmpty();
        assertThat(push.sendsFor(event)).isEmpty();
    }

    // ---- P10 rule 1 / AC-4 / EC-6 ----

    @Test
    void pushOffDropsTheNoticeAndSwitchingBackOnDoesNotSendItLater() {
        UUID user = newUser();
        String token = device(user);
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.PUSH_NOTIFICATIONS, false);
        UUID dropped;
        try {
            dropped = publish(user, "TEST");
            assertThat(dlqFor(dropped, Duration.ofSeconds(1))).as("acknowledged, not dead-lettered").isEmpty();
            assertThat(push.sendsFor(dropped)).isEmpty();
        } finally {
            FeatureFlagsTestAccess.enableAll(jdbc, flags);
        }

        UUID next = publish(user, "TEST");

        assertThat(push.awaitSends(next, 1)).extracting(ScriptedPushSender.Sent::token).containsExactly(token);
        assertThat(push.sendsFor(dropped)).as("never sent afterwards").isEmpty();
        assertThat(tokens(user)).containsExactly(token);
    }

    // ---- P17 AC-10: the transfer id reaches the device payload ----

    @Test
    void aTransferNoticeKeepsItsTransferIdForTheTap() {
        UUID user = newUser();
        device(user);
        UUID transfer = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        String json = "{\"eventId\":\"" + event + "\",\"userId\":\"" + user + "\",\"type\":\"TRANSFER_HELD\""
                + ",\"params\":{\"transferId\":\"" + transfer + "\"},\"createdAt\":\"" + Instant.now() + "\"}";
        rabbit.send(EXCHANGE, "notification.transfer_held",
                MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setContentType("application/json").build());

        assertThat(push.awaitSends(event, 1).get(0).push().transferId()).isEqualTo(transfer);
    }

    // ---- helpers ----

    private static PushSender.PushResult retryable() {
        return new PushSender.PushResult.Retryable("UNAVAILABLE", null);
    }

    private UUID newUser() {
        UUID id = UUID.randomUUID();
        String account = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("insert into app_user (id, email, password_hash, role, balance_minor, created_at, updated_at,"
                + " version, account_number) values (?, ?, 'x', 'USER', 0, now(), now(), 0, ?)",
                id, "w" + id.toString().substring(0, 8) + "@example.com", account);
        return id;
    }

    private String device(UUID user) {
        String token = DeviceApiIT.newToken();
        jdbc.update("insert into device_token (id, user_id, token, platform, created_at, last_seen_at)"
                + " values (?, ?, ?, 'ANDROID', now(), now())", UUID.randomUUID(), user, token);
        return token;
    }

    private List<String> tokens(UUID user) {
        return jdbc.queryForList("select token from device_token where user_id = ?", String.class, user);
    }

    private UUID publish(UUID user, String type) {
        return publish(UUID.randomUUID(), user, type);
    }

    private UUID publish(UUID event, UUID user, String type) {
        String json = "{\"eventId\":\"" + event + "\",\"userId\":\"" + user + "\",\"type\":\"" + type
                + "\",\"params\":{},\"createdAt\":\"" + Instant.now() + "\"}";
        rabbit.send(EXCHANGE, "notification." + type.toLowerCase(java.util.Locale.ROOT),
                MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setContentType("application/json").build());
        return event;
    }

    private Optional<Message> dlqFor(UUID event, Duration within) {
        return dlqMatching(body -> body.contains(event.toString()), within);
    }

    private Optional<Message> dlqMatching(java.util.function.Predicate<String> match, Duration within) {
        long deadline = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < deadline) {
            Message message = rabbit.receive(DLQ, 100);
            if (message != null && match.test(new String(message.getBody(), StandardCharsets.UTF_8))) {
                return Optional.of(message);
            }
        }
        return Optional.empty();
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            pause(50);
        }
        throw new AssertionError("timed out waiting for: " + what);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Stands in for FCM (an external boundary): records every send and plays scripted results per token. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ScriptedPushSender implements PushSender {

        record Sent(String token, Push push, PushResult result) {
        }

        private final List<Sent> sent = new CopyOnWriteArrayList<>();
        private final Map<String, Deque<PushResult>> scripts = new ConcurrentHashMap<>();

        @Bean
        @Primary
        ScriptedPushSender scriptedPushSender() {
            return this;
        }

        void script(String token, PushResult... results) {
            scripts.put(token, new ArrayDeque<>(List.of(results)));
        }

        @Override
        public PushResult send(String token, Push push) {
            Deque<PushResult> script = scripts.get(token);
            PushResult result;
            synchronized (this) {
                result = script == null || script.isEmpty() ? new PushResult.Sent() : script.poll();
            }
            sent.add(new Sent(token, push, result));
            return result;
        }

        List<Sent> sendsFor(UUID event) {
            return sent.stream().filter(s -> s.push().eventId().equals(event)).toList();
        }

        List<PushResult> results(UUID event) {
            return sendsFor(event).stream().map(Sent::result).toList();
        }

        List<Sent> awaitSends(UUID event, int count) {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                List<Sent> forEvent = sendsFor(event);
                if (forEvent.size() >= count) {
                    return forEvent;
                }
                pause(25);
            }
            throw new AssertionError("expected " + count + " send(s) for " + event + ", got " + sendsFor(event).size());
        }
    }
}
