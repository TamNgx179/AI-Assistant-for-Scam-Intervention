package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.Mode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * P12 rule 8 / EC-7 / AC-1 (Redis half): with nothing listening on the Redis port, the unique index
 * alone keeps ten parallel requests with one key to one transfer, the grey lane holds without asking
 * the AI (REDIS_DEGRADED), and the green lane still releases by rule.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET, TestProperties.RANDOM_MANAGEMENT_PORT,
            TestProperties.GOOGLE_WEB_CLIENT_ID, TestProperties.MAIL_PROVIDER,
            "spring.data.redis.host=127.0.0.1"
        })
@DirtiesContext
@ActiveProfiles("api")
@Import({AuthRedisDownIT.PostgresAndRabbitOnly.class, ScriptedAiConfig.class})
class TransferRedisDownIT {

    static final long AMOUNT = 300_000;

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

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
    void withoutRedisOneKeyStillMakesOneTransferGreyHoldsAndGreenReleases() throws Exception {
        TransferIT.User sender = newUser();
        TransferIT.User recipient = newUser();
        ScriptedAiConfig.SERVICE.mode = Mode.LOW;
        int callsBefore = ScriptedAiConfig.SERVICE.assessCalls.get();
        UUID key = UUID.randomUUID();

        List<HttpResponse<String>> responses = TransferIT.parallel(10, () -> transfer(sender, key, recipient.username()));

        Set<String> ids = new HashSet<>();
        for (HttpResponse<String> response : responses) {
            assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
            ids.add(JsonPath.read(response.body(), "$.id"));
        }
        assertThat(ids).hasSize(1);
        // The one 201 is the request that decided; a 200 replay may have read the row while it was
        // still ASSESSING, which the API allows.
        List<HttpResponse<String>> created = responses.stream().filter(r -> r.statusCode() == 201).toList();
        assertThat(created).hasSize(1);
        HttpResponse<String> held = created.get(0);
        assertThat(JsonPath.<String>read(held.body(), "$.status")).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(held.body(), "$.hold.reason")).isEqualTo("REDIS_DEGRADED");
        assertThat(ScriptedAiConfig.SERVICE.assessCalls.get()).as("the AI is not called without Redis").isEqualTo(callsBefore);
        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, sender.id()))
                .isEqualTo(1);

        // A familiar recipient within the baseline: green, released by rule even without Redis.
        jdbc.update("""
                insert into transfer (id, user_id, recipient_id, recipient_account_number, amount_minor, status, lane,
                    signals, idempotency_key, request_hash, created_at, decided_at, released_at)
                values (?::uuid, ?::uuid, ?::uuid, ?, ?, 'RELEASED', 'GREEN', '{}'::jsonb, ?::uuid, 'seed', ?, ?, ?)
                """, UUID.randomUUID().toString(), sender.id(), recipient.id(), recipient.accountNumber(), AMOUNT,
                UUID.randomUUID().toString(), java.sql.Timestamp.from(Instant.now()), java.sql.Timestamp.from(Instant.now()),
                java.sql.Timestamp.from(Instant.now()));
        HttpResponse<String> green = transfer(sender, UUID.randomUUID(), recipient.username());

        assertThat(green.statusCode()).as(green.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(green.body(), "$.status")).isEqualTo("RELEASED");
        assertThat(JsonPath.<String>read(green.body(), "$.lane")).isEqualTo("GREEN");
    }

    private TransferIT.User newUser() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + username + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        TransferIT.setPin(port, JsonPath.read(response.body(), "$.accessToken"));
        return new TransferIT.User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.user.accountNumber"), username);
    }

    @Test
    void pinLockDialogueReleaseAndCancellationStillWorkWithoutRedis() {
        TransferIT.User sender = newUser();
        TransferIT.User recipient = newUser();
        var created = transfer(sender, UUID.randomUUID(), recipient.accountNumber());
        String id = JsonPath.read(created.body(), "$.id");
        long version = ((Number) JsonPath.read(created.body(), "$.version")).longValue();
        int before = ScriptedAiConfig.SERVICE.converseCalls.get();
        for (int seq = 1; seq <= 2; seq++) {
            var answer = Http.send(Http.authedPostJson(port, sender.access(), "/v1/transfers/" + id + "/answers",
                    "{\"turnSeq\":" + seq + ",\"answer\":\"verified independently\"}"));
            assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        }
        assertThat(ScriptedAiConfig.SERVICE.converseCalls.get()).isEqualTo(before);
        jdbc.update("update transfer set decided_at=now()-interval '61 seconds' where id=?::uuid", id);
        var released = Http.send(Http.authedPostJson(port, sender.access(), "/v1/transfers/" + id + "/release",
                "{\"expectedVersion\":" + version + ",\"pin\":\"739184\"}"));
        assertThat(released.statusCode()).as(released.body()).isEqualTo(200);
        // A fresh recipient prevents the now-familiar pair from taking the green lane.
        var second = transfer(sender, UUID.randomUUID(), newUser().accountNumber());
        String other = JsonPath.read(second.body(), "$.id");
        long otherVersion = ((Number) JsonPath.read(second.body(), "$.version")).longValue();
        for (int attempt = 0; attempt < 5; attempt++) {
            AuthFlowIT.assertProblem(Http.send(Http.authedPostJson(port, sender.access(), "/v1/me/pin/change",
                    "{\"currentPin\":\"835179\",\"newPin\":\"628491\"}")), 403, "PIN_INVALID");
        }
        AuthFlowIT.assertProblem(transfer(sender, UUID.randomUUID(), recipient.accountNumber()), 429, "PIN_LOCKED");
        AuthFlowIT.assertProblem(Http.send(Http.authedPostJson(port, sender.access(), "/v1/transfers/" + other + "/release",
                "{\"expectedVersion\":" + otherVersion + ",\"pin\":\"739184\"}")), 429, "PIN_LOCKED");
        assertThat(Http.send(Http.authedPostJson(port, sender.access(), "/v1/transfers/" + other + "/cancel",
                "{\"expectedVersion\":" + otherVersion + "}")).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> transfer(TransferIT.User sender, UUID key, String recipient) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", TransferIT.body(recipient, AMOUNT, TransferIT.CALM, null))
                .header("Idempotency-Key", key.toString()), sender.access()));
    }
}
