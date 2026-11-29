package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.Mode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * P12 over real HTTP on PostgreSQL, Redis and RabbitMQ, with ai-service replaced by a scripted
 * in-process gRPC server behind the real adapter: lanes, idempotency races, money races, AI
 * failures, validation and who may see what.
 */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {
    // Room for the setup transfers of a test; the limit itself is checked with this value.
    "app.transfer.create-per-user=12",
    // Many deliberate AI failures across tests must not open the breaker for the others.
    "app.ai.circuit-breaker.sliding-window-size=1000"
})
class TransferIT {

    static final long AMOUNT = 200_000;
    static final String CALM = "{\"msFromOpenToConfirm\":20000,\"accountPasted\":false,\"backgroundCount\":0,\"confirmAttempts\":1}";
    static final String PASTED = "{\"msFromOpenToConfirm\":20000,\"accountPasted\":true,\"backgroundCount\":0,\"confirmAttempts\":1}";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    record User(String id, String access, String accountNumber, String username) {
    }

    @BeforeEach
    void calmAi() {
        ScriptedAiConfig.SERVICE.mode = Mode.LOW;
    }

    // ---- AC-4 / AC-5: grey lane, AI LOW, money moves once with two ledger entries and events ----

    @Test
    void aFirstTransferIsAssessedAndReleasedMovingTheMoneyOnce() {
        User sender = newUser();
        User recipient = newUser();
        int callsBefore = ScriptedAiConfig.SERVICE.assessCalls.get();

        HttpResponse<String> response = transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, "tiền cơm");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("RELEASED");
        assertThat(JsonPath.<String>read(response.body(), "$.lane")).isEqualTo("GREY");
        assertThat(JsonPath.<String>read(response.body(), "$.direction")).isEqualTo("OUT");
        assertThat(JsonPath.<String>read(response.body(), "$.counterparty.username")).isEqualTo(recipient.username());
        assertThat(JsonPath.<Integer>read(response.body(), "$.balanceMinor")).isEqualTo((int) (50_000_000 - AMOUNT));
        assertThat(ScriptedAiConfig.SERVICE.assessCalls.get()).isEqualTo(callsBefore + 1);
        String id = JsonPath.read(response.body(), "$.id");

        assertThat(balance(sender)).isEqualTo(50_000_000 - AMOUNT);
        assertThat(balance(recipient)).isEqualTo(50_000_000 + AMOUNT);
        assertThat(jdbc.queryForList("select direction from ledger_entry where transfer_id = ?::uuid order by direction",
                String.class, id)).containsExactly("CREDIT", "DEBIT");
        assertThat(outboxTypes(id)).containsExactly("transfer.released");
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where type = 'TRANSFER_RECEIVED' "
                + "and payload->>'userId' = ?", Integer.class, recipient.id())).isEqualTo(1);
        // P17 AC-10: the notice names the transfer, so a tap on the recipient's phone can open it.
        assertThat(jdbc.queryForObject("select payload->'params'->>'transferId' from outbox_event "
                + "where type = 'TRANSFER_RECEIVED' and payload->>'userId' = ?", String.class, recipient.id())).isEqualTo(id);
    }

    @Test
    void aFamiliarRecipientWithinTheBaselineIsReleasedWithoutAskingTheAi() {
        User sender = newUser();
        User recipient = newUser();
        assertThat(status(transfer(sender, UUID.randomUUID(), recipient.accountNumber(), AMOUNT, CALM, null))).isEqualTo("RELEASED");
        int callsBefore = ScriptedAiConfig.SERVICE.assessCalls.get();
        ScriptedAiConfig.SERVICE.mode = Mode.UNAVAILABLE; // would hold if it were asked

        HttpResponse<String> second = transfer(sender, UUID.randomUUID(), "@" + recipient.username(), AMOUNT, CALM, null);

        assertThat(status(second)).isEqualTo("RELEASED");
        assertThat(JsonPath.<String>read(second.body(), "$.lane")).isEqualTo("GREEN");
        assertThat(ScriptedAiConfig.SERVICE.assessCalls.get()).isEqualTo(callsBefore);
    }

    // ---- AC-4 / EC-4: the rules hold without asking the AI ----

    @Test
    void aNewRecipientWithAPastedAccountIsHeldByTheRulesAndTheAiIsNotAsked() {
        User sender = newUser();
        User recipient = newUser();
        int callsBefore = ScriptedAiConfig.SERVICE.assessCalls.get();

        HttpResponse<String> response = transfer(sender, UUID.randomUUID(), recipient.accountNumber(), AMOUNT, PASTED, null);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(status(response)).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(response.body(), "$.lane")).isEqualTo("RED");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.reason")).isEqualTo("RULES");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.mode")).isEqualTo("SCRIPTED");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.firstQuestion")).isNotBlank();
        assertThat(JsonPath.<String>read(response.body(), "$.hold.expiresAt")).isNotBlank();
        assertThat(ScriptedAiConfig.SERVICE.assessCalls.get()).isEqualTo(callsBefore);
        assertThat(balance(sender)).isEqualTo(50_000_000);
        assertThat(balance(recipient)).isEqualTo(50_000_000);
        String id = JsonPath.read(response.body(), "$.id");
        assertThat(jdbc.queryForObject("select count(*) from ledger_entry where transfer_id = ?::uuid", Integer.class, id)).isZero();
        assertThat(outboxTypes(id)).containsExactly("transfer.held");
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where type = 'TRANSFER_HELD' "
                + "and payload->>'userId' = ?", Integer.class, sender.id())).isEqualTo(1);
    }

    // ---- AC-3 / EC-3: no AI failure ever releases ----

    @Test
    void everyKindOfAiFailureHoldsAndNothingIsReleased() {
        for (Mode failure : List.of(Mode.SLOW, Mode.UNAVAILABLE, Mode.INVALID)) {
            User sender = newUser();
            User recipient = newUser();
            ScriptedAiConfig.SERVICE.mode = failure;

            long started = System.nanoTime();
            HttpResponse<String> response = transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null);
            long millis = (System.nanoTime() - started) / 1_000_000;

            assertThat(status(response)).as(failure.name()).isEqualTo("HELD");
            assertThat(JsonPath.<String>read(response.body(), "$.hold.reason")).as(failure.name()).isEqualTo("AI_UNAVAILABLE");
            assertThat(JsonPath.<String>read(response.body(), "$.hold.mode")).isEqualTo("SCRIPTED");
            assertThat(balance(sender)).isEqualTo(50_000_000);
            assertThat(millis).as("bounded by the 800 ms Assess deadline").isLessThan(1_800);
        }
    }

    @Test
    void aRiskyAssessmentHoldsWithTheAisQuestion() {
        User sender = newUser();
        User recipient = newUser();
        ScriptedAiConfig.SERVICE.mode = Mode.MEDIUM_WITH_QUESTION;

        HttpResponse<String> response = transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null);

        assertThat(status(response)).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.reason")).isEqualTo("AI_RISK");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.mode")).isEqualTo("AI");
        assertThat(JsonPath.<String>read(response.body(), "$.hold.firstQuestion")).isEqualTo(ScriptedAiConfig.QUESTION);
        String id = JsonPath.read(response.body(), "$.id");
        assertThat(jdbc.queryForObject("select risk_level from transfer where id = ?::uuid", String.class, id))
                .isEqualTo("MEDIUM");
    }

    // ---- AC-1 / EC-1: ten parallel requests with one key make one transfer ----

    @Test
    void tenParallelRequestsWithOneKeyCreateExactlyOneTransfer() throws Exception {
        User sender = newUser();
        User recipient = newUser();
        UUID key = UUID.randomUUID();

        List<HttpResponse<String>> responses = parallel(10, () -> transfer(sender, key, recipient.username(), AMOUNT, CALM, null));

        Set<String> ids = new HashSet<>();
        for (HttpResponse<String> response : responses) {
            assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
            ids.add(JsonPath.read(response.body(), "$.id"));
        }
        assertThat(ids).hasSize(1);
        assertThat(responses.stream().filter(r -> r.statusCode() == 201)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, sender.id()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ledger_entry where transfer_id = ?::uuid", Integer.class,
                ids.iterator().next())).isLessThanOrEqualTo(2);
        assertThat(balance(sender)).isEqualTo(50_000_000 - AMOUNT);
    }

    // ---- AC-2 / EC-2 ----

    @Test
    void theSameKeyWithAnotherAmountIsAConflict() {
        User sender = newUser();
        User recipient = newUser();
        UUID key = UUID.randomUUID();
        HttpResponse<String> first = transfer(sender, key, recipient.username(), AMOUNT, CALM, null);
        HttpResponse<String> replay = transfer(sender, key, recipient.username(), AMOUNT, CALM, null);

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(replay.body(), "$.id")).isEqualTo(JsonPath.read(first.body(), "$.id"));
        assertProblem(transfer(sender, key, recipient.username(), AMOUNT + 1, CALM, null), 409, "IDEMPOTENCY_KEY_REUSED");
        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, sender.id()))
                .isEqualTo(1);
    }

    // ---- AC-6 / EC-5 / EC-6: money races ----

    @Test
    void parallelTransfersNeverSpendMoreThanTheBalance() throws Exception {
        User sender = newUser();
        User recipient = newUser();
        assertThat(status(transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null))).isEqualTo("RELEASED");
        // Exactly five more transfers fit; ten are attempted at once on the green lane.
        jdbc.update("update app_user set balance_minor = ? where id = ?::uuid", 5 * AMOUNT, sender.id());

        List<HttpResponse<String>> responses = parallel(10,
                () -> transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null));

        assertThat(responses.stream().filter(r -> r.statusCode() == 201)).hasSize(5);
        assertThat(responses.stream().filter(r -> r.statusCode() == 422)).hasSize(5)
                .allSatisfy(r -> assertThat(JsonPath.<String>read(r.body(), "$.code")).isEqualTo("INSUFFICIENT_BALANCE"));
        assertThat(balance(sender)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid and status = 'RELEASED'",
                Integer.class, sender.id())).isEqualTo(6);
        assertThat(jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from ledger_entry where user_id = ?::uuid "
                + "and direction = 'CREDIT'", Long.class, recipient.id())).isEqualTo(6 * AMOUNT);
    }

    @Test
    void crossTransfersBetweenTwoUsersNeverDeadlockAndKeepTheTotal() throws Exception {
        User a = newUser();
        User b = newUser();
        assertThat(status(transfer(a, UUID.randomUUID(), b.username(), AMOUNT, CALM, null))).isEqualTo("RELEASED");
        assertThat(status(transfer(b, UUID.randomUUID(), a.username(), AMOUNT, CALM, null))).isEqualTo("RELEASED");

        List<HttpResponse<String>> responses = parallel(20, new java.util.function.Supplier<>() {
            private final java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();

            @Override
            public HttpResponse<String> get() {
                return n.getAndIncrement() % 2 == 0
                        ? transfer(a, UUID.randomUUID(), b.username(), AMOUNT, CALM, null)
                        : transfer(b, UUID.randomUUID(), a.username(), AMOUNT, CALM, null);
            }
        });

        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isEqualTo(201));
        assertThat(balance(a) + balance(b)).isEqualTo(100_000_000);
        assertThat(balance(a)).isEqualTo(50_000_000);
    }

    // ---- AC-7 / EC-11 / EC-12 ----

    @Test
    void invalidTransfersAreRefusedAndCreateNothing() {
        User sender = newUser();
        User recipient = newUser();

        assertProblem(transfer(sender, null, recipient.username(), AMOUNT, CALM, null), 400, "IDEMPOTENCY_KEY_INVALID");
        assertProblem(transfer(sender, UUID.randomUUID(), recipient.username(), 0, CALM, null), 400, "AMOUNT_OUT_OF_RANGE");
        assertProblem(transfer(sender, UUID.randomUUID(), recipient.username(), 50_000_001, CALM, null), 400,
                "AMOUNT_OUT_OF_RANGE");
        assertProblem(transfer(sender, UUID.randomUUID(), sender.username(), AMOUNT, CALM, null), 400, "TRANSFER_TO_SELF");
        assertProblem(transfer(sender, UUID.randomUUID(), "khong.ai.ca.9x", AMOUNT, CALM, null), 404, "ACCOUNT_NOT_FOUND");
        assertProblem(transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, "x".repeat(141)), 400,
                "VALIDATION_FAILED");
        assertProblem(transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT,
                "{\"msFromOpenToConfirm\":-1,\"accountPasted\":false,\"backgroundCount\":0,\"confirmAttempts\":1}", null),
                400, "VALIDATION_FAILED");
        jdbc.update("update app_user set balance_minor = ? where id = ?::uuid", AMOUNT - 1, sender.id());
        assertProblem(transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null), 422,
                "INSUFFICIENT_BALANCE");

        assertThat(jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, sender.id()))
                .isZero();
    }

    @Test
    void theThirteenthAttemptInAMinuteIsRateLimited() {
        User sender = newUser();
        User recipient = newUser();
        jdbc.update("update app_user set balance_minor = ? where id = ?::uuid", 1_000L, sender.id());
        // Each refused transfer (422) still counts: the limit is on attempts to create.
        UUID firstKey = UUID.randomUUID();
        for (int i = 0; i < 12; i++) {
            HttpResponse<String> response = transfer(sender, i == 0 ? firstKey : UUID.randomUUID(), recipient.username(),
                    AMOUNT, CALM, null);
            assertThat(response.statusCode()).as("request %d", i + 1).isEqualTo(422);
        }
        HttpResponse<String> limited = transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, null);
        assertProblem(limited, 429, "RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    // ---- AC-8 / EC-9: who may see what ----

    @Test
    void theSenderSeesEverythingTheRecipientOnlyReleasedTransfersAndOthersNothing() {
        User sender = newUser();
        User recipient = newUser();
        User stranger = newUser();
        String released = JsonPath.read(transfer(sender, UUID.randomUUID(), recipient.username(), AMOUNT, CALM, "quà").body(), "$.id");
        String held = JsonPath.read(transfer(sender, UUID.randomUUID(), newUser().accountNumber(), AMOUNT, PASTED, null).body(), "$.id");

        HttpResponse<String> asRecipient = get(recipient, "/v1/transfers/" + released);
        assertThat(asRecipient.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(asRecipient.body(), "$.direction")).isEqualTo("IN");
        assertThat(JsonPath.<String>read(asRecipient.body(), "$.counterparty.username")).isEqualTo(sender.username());
        assertThat(JsonPath.<String>read(asRecipient.body(), "$.note")).isEqualTo("quà");
        assertThat(asRecipient.body()).doesNotContain("\"lane\"").doesNotContain("\"hold\"");

        assertThat(JsonPath.<String>read(get(sender, "/v1/transfers/" + held).body(), "$.hold.reason")).isEqualTo("RULES");
        assertProblem(get(stranger, "/v1/transfers/" + released), 404, "TRANSFER_NOT_FOUND");
        assertProblem(get(recipient, "/v1/transfers/" + UUID.randomUUID()), 404, "TRANSFER_NOT_FOUND");

        HttpResponse<String> page1 = get(sender, "/v1/transfers?limit=1");
        assertThat(JsonPath.<List<String>>read(page1.body(), "$.items[*].id")).containsExactly(held);
        String cursor = JsonPath.read(page1.body(), "$.nextCursor");
        HttpResponse<String> page2 = get(sender, "/v1/transfers?limit=1&cursor=" + cursor);
        assertThat(JsonPath.<List<String>>read(page2.body(), "$.items[*].id")).containsExactly(released);
        assertThat(JsonPath.<List<String>>read(get(recipient, "/v1/transfers").body(), "$.items[*].direction"))
                .containsExactly("IN");
        assertThat(JsonPath.<List<Object>>read(get(stranger, "/v1/transfers").body(), "$.items")).isEmpty();
        assertProblem(get(sender, "/v1/transfers?limit=51"), 400, "LIMIT_OUT_OF_RANGE");
    }

    @Test
    void reviewersCannotTransfer() {
        String reviewer = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE))).body(), "$.accessToken");
        User recipient = newUser();
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body(recipient.username(), AMOUNT, CALM, null))
                .header("Idempotency-Key", UUID.randomUUID().toString()), reviewer)), 403, "FORBIDDEN");
    }

    // ---- helpers ----

    User newUser() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + username + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        TransferIT.setPin(port, JsonPath.read(response.body(), "$.accessToken"));
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.user.accountNumber"), username);
    }

    static void setPin(int port, String access) {
        HttpResponse<String> response = Http.send(Http.bearer(Http.postJson(port, "/v1/me/pin", "{\"pin\":\"739184\"}")
                .method("PUT", HttpRequest.BodyPublishers.ofString("{\"pin\":\"739184\"}")), access));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
    }

    HttpResponse<String> transfer(User sender, UUID key, String recipient, long amount, String signals, String note) {
        HttpRequest.Builder request = Http.bearer(Http.postJson(port, "/v1/transfers", body(recipient, amount, signals, note)),
                sender.access());
        if (key != null) {
            request.header("Idempotency-Key", key.toString());
        }
        return Http.send(request);
    }

    static String body(String recipient, long amount, String signals, String note) {
        return "{\"pin\":\"739184\",\"recipient\":\"" + recipient + "\",\"amountMinor\":" + amount + ",\"signals\":" + signals
                + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}";
    }

    HttpResponse<String> get(User user, String path) {
        return Http.send(Http.bearer(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET(), user.access()));
    }

    long balance(User user) {
        return jdbc.queryForObject("select balance_minor from app_user where id = ?::uuid", Long.class, user.id());
    }

    List<String> outboxTypes(String transferId) {
        return jdbc.queryForList("select type from outbox_event where payload->>'transferId' = ? order by id", String.class,
                transferId);
    }

    static String status(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
        return JsonPath.read(response.body(), "$.status");
    }

    static List<HttpResponse<String>> parallel(int count, java.util.function.Supplier<HttpResponse<String>> call)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return call.get();
            }));
        }
        start.countDown();
        List<HttpResponse<String>> responses = new ArrayList<>();
        for (Future<HttpResponse<String>> future : futures) {
            responses.add(future.get());
        }
        pool.shutdown();
        return responses;
    }
}
