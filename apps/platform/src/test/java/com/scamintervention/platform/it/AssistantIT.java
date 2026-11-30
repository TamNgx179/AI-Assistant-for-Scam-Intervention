package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.ScriptedRiskService.AssistantMode;
import com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AssistantRole;

/** P19 safety assistant: real HTTP, PostgreSQL and Redis; the AI is the scripted in-process gRPC service. */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {
    "app.assistant.messages-per-minute=5",
    "app.assistant.messages-per-day=8",
    "app.assistant.history-turns=4",
    "app.ai.deadlines.assistant=1s",
    "app.ai.circuit-breaker.sliding-window-size=1000"
})
class AssistantIT {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RedisRateLimiter rateLimiter;

    record User(String id, String access) {
    }

    static final ScriptedAiConfig.ScriptedRiskService AI = ScriptedAiConfig.SERVICE;

    @BeforeEach
    void calmAi() {
        AI.assistantMode = AssistantMode.OK;
        AI.assistantDelayMillis = 1500;
    }

    // ---- AC-1 and AC-2: stored pair with suggestions, idempotent retry without a second AI call ----

    @Test
    void aQuestionIsAnsweredStoredInOrderAndARetryReturnsTheSamePairWithoutCallingTheAiAgain() {
        User a = newUser();
        UUID client = UUID.randomUUID();
        int before = AI.assistantCalls.get();
        HttpResponse<String> first = ask(a, client, "Có người gọi bảo tôi là công an, đúng không?");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(first.body(), "$.question.role")).isEqualTo("USER");
        assertThat(JsonPath.<String>read(first.body(), "$.question.clientMessageId")).isEqualTo(client.toString());
        assertThat(JsonPath.<String>read(first.body(), "$.answer.role")).isEqualTo("ASSISTANT");
        assertThat(JsonPath.<String>read(first.body(), "$.answer.text")).isEqualTo(ScriptedAiConfig.ScriptedRiskService.ASSISTANT_ANSWER);
        assertThat(JsonPath.<Boolean>read(first.body(), "$.answer.fallback")).isFalse();
        assertThat(JsonPath.<List<String>>read(first.body(), "$.answer.suggestions")).containsExactly("Hỏi tiếp 1", "Hỏi tiếp 2");

        HttpResponse<String> retry = ask(a, client, "Có người gọi bảo tôi là công an, đúng không?");
        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(retry.body(), "$.answer.id")).isEqualTo(JsonPath.<String>read(first.body(), "$.answer.id"));
        assertThat(AI.assistantCalls.get() - before).isEqualTo(1);

        assertThat(ask(a, UUID.randomUUID(), "Còn tin nhắn trúng thưởng thì sao?").statusCode()).isEqualTo(201);
        HttpResponse<String> history = get(a, "/v1/assistant/messages");
        assertThat(history.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(history.body(), "$.items[*].role")).containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT");
        assertThat(JsonPath.<Boolean>read(history.body(), "$.hasOlder")).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from assistant_message where user_id = ?::uuid", Integer.class, a.id())).isEqualTo(4);
    }

    // ---- AC-3 and EC-2: every kind of failure gives a stored topic answer marked fallback ----

    @Test
    void timeoutErrorAndInvalidAnswersAllGiveAStoredTopicFallback() {
        User a = newUser();
        record Case(AssistantMode mode, String question, String expected) {
        }
        List<Case> cases = List.of(
                new Case(AssistantMode.SLOW, "Họ đòi mã OTP của tôi", "Mã OTP"),
                new Case(AssistantMode.ERROR, "Có việc nhẹ lương cao làm nhiệm vụ", "Việc nhẹ lương cao"),
                new Case(AssistantMode.BLANK, "Đầu tư tiền ảo lãi 30% có ổn không", "đầu tư"),
                new Case(AssistantMode.TOO_LONG, "Có nên bấm link này", "Đường dẫn lạ"));
        for (Case c : cases) {
            AI.assistantMode = c.mode();
            long start = System.nanoTime();
            HttpResponse<String> response = ask(a, UUID.randomUUID(), c.question());
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertThat(response.statusCode()).as(c.mode() + " " + response.body()).isEqualTo(201);
            assertThat(JsonPath.<Boolean>read(response.body(), "$.answer.fallback")).as(c.mode().name()).isTrue();
            assertThat(JsonPath.<String>read(response.body(), "$.answer.text")).as(c.mode().name()).containsIgnoringCase(c.expected());
            assertThat(JsonPath.<List<String>>read(response.body(), "$.answer.suggestions")).hasSize(3);
            assertThat(millis).as("answered within the deadline plus processing").isLessThan(3000);
        }
        HttpResponse<String> history = get(a, "/v1/assistant/messages");
        assertThat(JsonPath.<List<Boolean>>read(history.body(), "$.items[?(@.role == 'ASSISTANT')].fallback"))
                .containsExactly(true, true, true, true);
    }

    @Test
    void tooManySuggestionsCountAsInvalid() {
        User a = newUser();
        AI.assistantMode = AssistantMode.TOO_MANY_SUGGESTIONS;
        HttpResponse<String> response = ask(a, UUID.randomUUID(), "Xin chào");
        assertThat(JsonPath.<Boolean>read(response.body(), "$.answer.fallback")).isTrue();
    }

    // ---- AC-4: only masked text and recent assistant turns reach the AI ----

    @Test
    void theAiGetsMaskedTextAnOpaqueReferenceAndOnlyRecentAssistantTurns() {
        User a = newUser();
        ask(a, UUID.randomUUID(), "Câu đầu tiên");
        ask(a, UUID.randomUUID(), "Câu thứ hai gửi về lan.anh@example.com");
        AI.assistantRequests.clear();
        HttpResponse<String> response = ask(a, UUID.randomUUID(),
                "Họ bảo chuyển vào STK 1234 5678 90, gọi 0909.123.456 và vào https://bank-verify.example/login?id=7");
        assertThat(response.statusCode()).isEqualTo(201);
        AssistantChatRequest sent = AI.assistantRequests.poll();
        assertThat(sent).isNotNull();
        assertThat(sent.getMessage()).isEqualTo("Họ bảo chuyển vào STK [SO], gọi [SO] và vào [LINK bank-verify.example]");
        assertThat(sent.getLocale()).isEqualTo("vi");
        assertThat(sent.getUserRef()).hasSize(32).doesNotContain(a.id()).doesNotContain(a.id().replace("-", ""));
        // history-turns=4: the two earlier pairs, oldest first, masked; never the new question itself.
        assertThat(sent.getHistoryList()).hasSize(4);
        assertThat(sent.getHistory(0).getRole()).isEqualTo(AssistantRole.ASSISTANT_ROLE_USER);
        assertThat(sent.getHistory(0).getText()).isEqualTo("Câu đầu tiên");
        assertThat(sent.getHistory(1).getRole()).isEqualTo(AssistantRole.ASSISTANT_ROLE_ASSISTANT);
        assertThat(sent.getHistory(2).getText()).isEqualTo("Câu thứ hai gửi về [EMAIL]");
        String wire = sent.toString();
        String accountNumber = jdbc.queryForObject("select account_number from app_user where id = ?::uuid", String.class, a.id());
        assertThat(wire).doesNotContain(accountNumber).doesNotContain(a.id()).doesNotContain("1234 5678 90")
                .doesNotContain("example.com").doesNotContain("balance").doesNotContain("threshold");
        // The stored question keeps what the user wrote; only the AI copy is masked.
        assertThat(JsonPath.<String>read(response.body(), "$.question.text")).contains("1234 5678 90");
    }

    // ---- AC-5: minute and day limits, nothing stored or sent once limited ----

    @Test
    void theMinuteAndDayLimitsAnswerRateLimitedAndStoreNothing() {
        User a = newUser();
        for (int i = 0; i < 5; i++) {
            assertThat(ask(a, UUID.randomUUID(), "Câu " + i).statusCode()).isEqualTo(201);
        }
        int calls = AI.assistantCalls.get();
        HttpResponse<String> limited = ask(a, UUID.randomUUID(), "Câu thứ sáu");
        assertProblem(limited, 429, "RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(AI.assistantCalls.get()).isEqualTo(calls);
        assertThat(jdbc.queryForObject("select count(*) from assistant_message where user_id = ?::uuid", Integer.class, a.id())).isEqualTo(10);

        User b = newUser();
        for (int i = 0; i < 8; i++) {
            rateLimiter.hit("assistant-day-user", b.id(), 1000, Duration.ofDays(1));
        }
        assertProblem(ask(b, UUID.randomUUID(), "Một câu"), 429, "RATE_LIMITED");
        assertThat(jdbc.queryForObject("select count(*) from assistant_message where user_id = ?::uuid", Integer.class, b.id())).isZero();
    }

    // ---- AC-6 and EC-4: delete own history only, nobody reads another's, account deletion cascades ----

    @Test
    void deletingRemovesOnlyTheCallersHistoryAndAccountDeletionRemovesItToo() {
        User a = newUser();
        User b = newUser();
        ask(a, UUID.randomUUID(), "Câu của A");
        ask(b, UUID.randomUUID(), "Câu của B");
        assertThat(JsonPath.<List<String>>read(get(a, "/v1/assistant/messages").body(), "$.items[*].text")).contains("Câu của A")
                .doesNotContain("Câu của B");

        assertThat(delete(a).statusCode()).isEqualTo(204);
        assertThat(JsonPath.<List<Object>>read(get(a, "/v1/assistant/messages").body(), "$.items")).isEmpty();
        assertThat(JsonPath.<List<String>>read(get(b, "/v1/assistant/messages").body(), "$.items[*].text")).contains("Câu của B");

        jdbc.update("delete from app_user where id = ?::uuid", b.id());
        assertThat(jdbc.queryForObject("select count(*) from assistant_message where user_id = ?::uuid", Integer.class, b.id())).isZero();
    }

    // ---- AC-7: flag off ----

    @Test
    void theFlagSwitchesTheAssistantOffButDeletingStillWorks() {
        User a = newUser();
        ask(a, UUID.randomUUID(), "Câu trước khi tắt");
        String admin = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE))).body(), "$.accessToken");
        flag(admin, "ASSISTANT", false);
        try {
            assertProblem(ask(a, UUID.randomUUID(), "Câu khi tắt"), 403, "FEATURE_DISABLED");
            assertProblem(get(a, "/v1/assistant/messages"), 403, "FEATURE_DISABLED");
            assertThat(delete(a).statusCode()).isEqualTo(204);
        } finally {
            flag(admin, "ASSISTANT", true);
        }
        assertThat(JsonPath.<List<Object>>read(get(a, "/v1/assistant/messages").body(), "$.items")).isEmpty();
    }

    // ---- EC-1 and EC-3: invalid text and paging ----

    @Test
    void invalidTextIsRefusedAndHistoryPages() {
        User a = newUser();
        assertProblem(ask(a, UUID.randomUUID(), "   "), 400, "ASSISTANT_TEXT_INVALID");
        assertProblem(ask(a, UUID.randomUUID(), "x".repeat(1001)), 400, "ASSISTANT_TEXT_INVALID");
        assertThat(jdbc.queryForObject("select count(*) from assistant_message where user_id = ?::uuid", Integer.class, a.id())).isZero();

        ask(a, UUID.randomUUID(), "Một");
        ask(a, UUID.randomUUID(), "Hai");
        HttpResponse<String> last = get(a, "/v1/assistant/messages?limit=2");
        assertThat(JsonPath.<List<String>>read(last.body(), "$.items[*].role")).containsExactly("USER", "ASSISTANT");
        assertThat(JsonPath.<String>read(last.body(), "$.items[0].text")).isEqualTo("Hai");
        assertThat(JsonPath.<Boolean>read(last.body(), "$.hasOlder")).isTrue();
        int oldest = JsonPath.read(last.body(), "$.items[0].seq");
        HttpResponse<String> older = get(a, "/v1/assistant/messages?limit=2&before=" + oldest);
        assertThat(JsonPath.<String>read(older.body(), "$.items[0].text")).isEqualTo("Một");
        assertThat(JsonPath.<Boolean>read(older.body(), "$.hasOlder")).isFalse();
        assertProblem(get(a, "/v1/assistant/messages?limit=0"), 400, "LIMIT_OUT_OF_RANGE");
        assertProblem(get(a, "/v1/assistant/messages?limit=51"), 400, "LIMIT_OUT_OF_RANGE");
    }

    @Test
    void staffAndAnonymousCallersCannotUseTheAssistant() {
        assertThat(Http.send(Http.get(port, "/v1/assistant/messages")).statusCode()).isEqualTo(401);
        String admin = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE))).body(), "$.accessToken");
        assertThat(Http.send(Http.bearer(Http.get(port, "/v1/assistant/messages"), admin)).statusCode()).isEqualTo(403);
    }

    // ---- helpers ----

    HttpResponse<String> ask(User user, UUID client, String text) {
        String quoted = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/assistant/messages",
                "{\"clientMessageId\":\"" + client + "\",\"text\":" + quoted + "}"), user.access()));
    }

    HttpResponse<String> get(User user, String path) {
        return Http.send(Http.bearer(Http.get(port, path), user.access()));
    }

    HttpResponse<String> delete(User user) {
        return Http.send(Http.bearer(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/assistant/messages")).DELETE(),
                user.access()));
    }

    void flag(String admin, String key, boolean enabled) {
        HttpResponse<String> list = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), admin));
        List<Integer> versions = JsonPath.read(list.body(), "$[?(@.key == '" + key + "')].version");
        String json = "{\"enabled\":" + enabled + ",\"expectedVersion\":" + versions.get(0) + ",\"reason\":\"assistant test\"}";
        HttpResponse<String> changed = Http.send(Http.bearer(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/admin/feature-flags/" + key))
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(json)), admin));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
    }

    User newUser() {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"));
    }

    static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
    }
}
