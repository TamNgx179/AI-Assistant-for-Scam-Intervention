package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.Mode;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.ScriptedRiskService.AssistantMode;
import com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * P29 over real HTTP on PostgreSQL and Redis (docs/spec.md rules 71-79): the score decides after the
 * hard rules, a WARN goes through only after the assistant's check finished without a red flag (the
 * server's own verdict), a HIGH is always held without asking Assess, and the precheck id counts once,
 * for its owner, recipient and amount.
 */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {"app.transfer.create-per-user=30", "app.ai.circuit-breaker.sliding-window-size=1000",
        "app.risk-score.chat-per-hour=6"})
class TransferRiskScoreIT {

    static final long AMOUNT = 200_000;
    static final String CALM = TransferPrecheckIT.signals(null, null);
    static final String IN_CALL = TransferPrecheckIT.signals(true, null);
    static final ScriptedAiConfig.ScriptedRiskService AI = ScriptedAiConfig.SERVICE;

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    record User(String id, String access, String accountNumber) {
    }

    @BeforeEach
    void calmAi() {
        AI.mode = Mode.LOW;
        AI.assistantMode = AssistantMode.OK;
    }

    // ---- CP1 condition 3: an ordinary transfer to a new recipient (p about 0.10) is released ----
    @Test
    void anOrdinaryTransferToANewRecipientIsReleased() {
        User sender = newUser();
        User recipient = newUser();
        HttpResponse<String> check = precheck(sender, recipient, AMOUNT, CALM);
        assertThat(JsonPath.<String>read(check.body(), "$.level")).as(check.body()).isEqualTo("NONE");
        assertThat(JsonPath.<Double>read(check.body(), "$.score")).isEqualTo(0.1);
        assertThat(JsonPath.<Boolean>read(check.body(), "$.pause")).isFalse();
        assertThat(prechecks(sender)).isZero();
        int assessed = AI.assessCalls.get();
        HttpResponse<String> created = transfer(sender, recipient, AMOUNT, CALM, null);
        assertThat(status(created)).isEqualTo("RELEASED");
        assertThat(AI.assessCalls.get()).as("grey lane still asks Assess").isEqualTo(assessed + 1);
    }

    // ---- WARN without a chat is held RISK_SCORE_WARN, with or without the precheck id (EC-2, EC-5) ----
    @Test
    void aWarnWithoutAChatIsHeld() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        // Only the greeting and question 1: nothing answered yet.
        HttpResponse<String> greeting = chat(sender, precheckId, null);
        assertThat(JsonPath.<Integer>read(greeting.body(), "$.answered")).as(greeting.body()).isZero();
        assertThat(JsonPath.<String>read(greeting.body(), "$.question.id")).isEqualTo("Q1");
        // Two of three answered: still not finished.
        answer(sender, precheckId, "NO");
        answer(sender, precheckId, "NO");
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, precheckId))).isEqualTo("RISK_SCORE_WARN");
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, null))).isEqualTo("RISK_SCORE_WARN");
    }

    // ---- WARN after a finished check without a red flag goes on to the lanes: grey, Assess LOW, released ----
    @Test
    void aWarnAfterTheCheckIsReleasedAndThePrecheckIsUsedOnce() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        HttpResponse<String> greeting = chat(sender, precheckId, null);
        assertThat(greeting.statusCode()).as(greeting.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(greeting.body(), "$.answer")).isEqualTo(ScriptedAiConfig.ScriptedRiskService.CHECK_GREETING);
        assertThat(JsonPath.<Integer>read(greeting.body(), "$.question.number")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(greeting.body(), "$.question.total")).isEqualTo(3);
        // A typed answer, masked before it leaves, read as NO by the AI.
        HttpResponse<String> typed = chat(sender, precheckId, "không, số tài khoản 0123456789 là của em tôi");
        assertThat(typed.statusCode()).as(typed.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(typed.body(), "$.answer")).isEqualTo(ScriptedAiConfig.ScriptedRiskService.CHECK_BRIDGE);
        assertThat(JsonPath.<String>read(typed.body(), "$.question.id")).isEqualTo("Q2");
        assertThat(JsonPath.<Integer>read(typed.body(), "$.answered")).isEqualTo(1);
        // What ai-service got: reason codes, the precheck reference, the asked ids, masked text; no number, no amount.
        AssistantChatRequest sent = lastAssistantRequest();
        assertThat(sent.getCheckMode()).isTrue();
        assertThat(sent.getContextCodesList()).startsWith("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(sent.getAskedIdsList()).containsExactly("Q1");
        assertThat(sent.getPrecheckRef()).isEqualTo(precheckId);
        assertThat(sent.getMessage()).contains("[SO]").doesNotContain("0123456789");
        assertThat(sent.toString()).doesNotContain(recipient.accountNumber(), Long.toString(AMOUNT));
        answer(sender, precheckId, "NO");
        HttpResponse<String> last = answer(sender, precheckId, "NO");
        assertThat(JsonPath.<String>read(last.body(), "$.verdict")).as(last.body()).isEqualTo("OK");
        assertThat(JsonPath.<Object>read(last.body(), "$.question")).isNull();
        assertThat(jdbc.queryForObject("select verdict from transfer_precheck where id = ?::uuid", String.class, precheckId)).isEqualTo("OK");

        int assessed = AI.assessCalls.get();
        HttpResponse<String> created = transfer(sender, recipient, AMOUNT, IN_CALL, precheckId);
        assertThat(status(created)).isEqualTo("RELEASED");
        assertThat(AI.assessCalls.get()).isEqualTo(assessed + 1);
        assertThat(jdbc.queryForObject("select used_by from transfer_precheck where id = ?::uuid", UUID.class, precheckId))
                .isEqualTo(UUID.fromString(JsonPath.read(created.body(), "$.id")));
        // Used: the check of this precheck is closed.
        assertProblem(answer(sender, precheckId, "NO"), 404, "PRECHECK_NOT_FOUND");
    }

    // ---- a red-flag answer: the check ends RED_FLAG and the WARN is held ----
    @Test
    void aRedFlagAnswerHoldsTheWarn() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        chat(sender, precheckId, null);
        answer(sender, precheckId, "YES");
        answer(sender, precheckId, "NO");
        HttpResponse<String> last = answer(sender, precheckId, "NO");
        assertThat(JsonPath.<String>read(last.body(), "$.verdict")).as(last.body()).isEqualTo("RED_FLAG");
        int assessed = AI.assessCalls.get();
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, precheckId))).isEqualTo("RISK_SCORE_WARN");
        assertThat(AI.assessCalls.get()).isEqualTo(assessed);
        // The server's verdict, not the app's: a finished check cannot be answered again.
        HttpResponse<String> again = answer(sender, precheckId, "NO");
        assertProblem(again, 404, "PRECHECK_NOT_FOUND");
    }

    // ---- an unsure answer (button or unclear text): the check ends UNSURE and the WARN goes through ----
    @Test
    void anUnsureCheckLetsTheWarnThrough() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        chat(sender, precheckId, null);
        answer(sender, precheckId, "UNSURE");
        HttpResponse<String> unclear = chat(sender, precheckId, "để tôi nghĩ đã");
        assertThat(JsonPath.<Integer>read(unclear.body(), "$.answered")).as(unclear.body()).isEqualTo(2);
        HttpResponse<String> last = answer(sender, precheckId, "NO");
        assertThat(JsonPath.<String>read(last.body(), "$.verdict")).isEqualTo("UNSURE");
        // Opening the finished check again only repeats the verdict.
        assertThat(JsonPath.<String>read(chat(sender, precheckId, null).body(), "$.verdict")).isEqualTo("UNSURE");
        assertThat(status(transfer(sender, recipient, AMOUNT, IN_CALL, precheckId))).isEqualTo("RELEASED");
    }

    // ---- HIGH is held RISK_SCORE_HIGH even after the chat, and Assess is not asked ----
    @Test
    void aHighScoreIsHeldWithoutAssess() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = finished(sender, recipient, 40_000_000, IN_CALL, "HIGH");
        int assessed = AI.assessCalls.get();
        HttpResponse<String> created = transfer(sender, recipient, 40_000_000, IN_CALL, precheckId);
        assertThat(status(created)).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(created.body(), "$.hold.reason")).isEqualTo("RISK_SCORE_HIGH");
        assertThat(AI.assessCalls.get()).isEqualTo(assessed);
        assertThat(balance(sender)).isEqualTo(50_000_000);
    }

    // ---- another user's, an expired, a different-amount or a used precheck counts as no chat (EC-1) ----
    @Test
    void aPrecheckOfAnotherUserExpiredOrForAnotherAmountCountsAsNoChat() {
        User sender = newUser();
        User other = newUser();
        User recipient = newUser();
        String mine = finished(sender, recipient, AMOUNT);
        assertProblem(chat(other, mine, null), 404, "PRECHECK_NOT_FOUND");
        assertThat(reason(transfer(other, recipient, AMOUNT, IN_CALL, mine))).isEqualTo("RISK_SCORE_WARN");
        // The other user's attempt did not use it up.
        assertThat(jdbc.queryForObject("select used_at is null from transfer_precheck where id = ?::uuid", Boolean.class, mine)).isTrue();

        String expired = finished(sender, recipient, AMOUNT);
        jdbc.update("update transfer_precheck set expires_at = now() - interval '1 minute' where id = ?::uuid", expired);
        assertProblem(chat(sender, expired, null), 404, "PRECHECK_NOT_FOUND");
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, expired))).isEqualTo("RISK_SCORE_WARN");

        assertThat(reason(transfer(sender, recipient, AMOUNT + 1_000, IN_CALL, mine))).isEqualTo("RISK_SCORE_WARN");
        // Single use: that attempt used it, so the right amount now counts as no chat either.
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, mine))).isEqualTo("RISK_SCORE_WARN");
        assertProblem(chat(sender, UUID.randomUUID().toString(), null), 404, "PRECHECK_NOT_FOUND");
    }

    // ---- ai-service down: grey is still held, and the chat still answers (EC-4) ----
    @Test
    void whenAiServiceIsDownGreyIsHeldAndTheChatFallsBack() {
        User sender = newUser();
        User recipient = newUser();
        String precheckId = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        AI.assistantMode = AssistantMode.ERROR;
        HttpResponse<String> greeting = chat(sender, precheckId, null);
        assertThat(greeting.statusCode()).as(greeting.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(greeting.body(), "$.source")).isEqualTo("PLATFORM");
        assertThat(JsonPath.<String>read(greeting.body(), "$.question.id")).isEqualTo("FALLBACK");
        // The platform asks its own three questions; a typed answer counts as UNSURE.
        HttpResponse<String> typed = chat(sender, precheckId, "không có ai cả");
        assertThat(JsonPath.<Boolean>read(typed.body(), "$.fallback")).as(typed.body()).isTrue();
        assertThat(JsonPath.<String>read(typed.body(), "$.question.id")).isEqualTo("CALL_SECRET");
        answer(sender, precheckId, "NO");
        HttpResponse<String> last = answer(sender, precheckId, "NO");
        assertThat(JsonPath.<String>read(last.body(), "$.verdict")).as(last.body()).isEqualTo("UNSURE");
        AI.mode = Mode.UNAVAILABLE;
        assertThat(reason(transfer(sender, recipient, AMOUNT, IN_CALL, precheckId))).isEqualTo("AI_UNAVAILABLE");
        assertThat(reason(transfer(sender, newUser(), AMOUNT, CALM, null))).isEqualTo("AI_UNAVAILABLE");
    }

    // ---- the hard rules still come first: pasted account with a new recipient stays RULES (red) ----
    @Test
    void theHardRulesComeBeforeTheScore() {
        User sender = newUser();
        User recipient = newUser();
        String pasted = "{\"msFromOpenToConfirm\":20000,\"accountPasted\":true,\"backgroundCount\":0,\"confirmAttempts\":1,"
                + "\"callActive\":true}";
        String precheckId = finished(sender, recipient, AMOUNT, pasted, "WARN");
        HttpResponse<String> created = transfer(sender, recipient, AMOUNT, pasted, precheckId);
        assertThat(JsonPath.<String>read(created.body(), "$.lane")).as(created.body()).isEqualTo("RED");
        assertThat(JsonPath.<String>read(created.body(), "$.hold.reason")).isEqualTo("RULES");
    }

    // ---- at most chat-per-hour answers per user and hour; opening does not count (EC-3) ----
    @Test
    void theCheckIsLimitedPerUserAndHour() {
        User sender = newUser();
        User recipient = newUser();
        String first = finished(sender, recipient, AMOUNT);
        finished(sender, recipient, AMOUNT);
        String third = precheckId(sender, recipient, AMOUNT, IN_CALL, "WARN");
        for (int i = 0; i < 3; i++) {
            assertThat(chat(sender, third, null).statusCode()).isEqualTo(200);
        }
        assertProblem(answer(sender, third, "NO"), 429, "RATE_LIMITED");
        // Nothing was created; a finished check still lets the transfer through.
        assertThat(status(transfer(sender, recipient, AMOUNT, IN_CALL, first))).isEqualTo("RELEASED");
    }

    // ---- helpers ----

    /** A WARN precheck whose check finished OK (three NO answers). */
    String finished(User sender, User recipient, long amount) {
        return finished(sender, recipient, amount, IN_CALL, "WARN");
    }

    String finished(User sender, User recipient, long amount, String signals, String level) {
        String id = precheckId(sender, recipient, amount, signals, level);
        assertThat(chat(sender, id, null).statusCode()).isEqualTo(200);
        for (int i = 0; i < 3; i++) {
            HttpResponse<String> answered = answer(sender, id, "NO");
            assertThat(answered.statusCode()).as(answered.body()).isEqualTo(200);
        }
        return id;
    }

    HttpResponse<String> answer(User sender, String precheckId, String choice) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers/precheck/" + precheckId + "/assistant",
                "{\"choice\":\"" + choice + "\"}"), sender.access()));
    }

    String precheckId(User sender, User recipient, long amount, String signals, String level) {
        HttpResponse<String> check = precheck(sender, recipient, amount, signals);
        assertThat(check.statusCode()).as(check.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(check.body(), "$.level")).as(check.body()).isEqualTo(level);
        return JsonPath.read(check.body(), "$.precheckId");
    }

    AssistantChatRequest lastAssistantRequest() {
        AssistantChatRequest last = null;
        for (AssistantChatRequest request : AI.assistantRequests) {
            last = request;
        }
        return last;
    }

    HttpResponse<String> precheck(User sender, User recipient, long amount, String signals) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers/precheck",
                TransferPrecheckIT.body(recipient.accountNumber(), amount, signals)), sender.access()));
    }

    HttpResponse<String> chat(User sender, String precheckId, String message) {
        String body = message == null ? "{}" : "{\"message\":\"" + message + "\"}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers/precheck/" + precheckId + "/assistant", body),
                sender.access()));
    }

    HttpResponse<String> transfer(User sender, User recipient, long amount, String signals, String precheckId) {
        String body = "{\"pin\":\"739184\",\"recipient\":\"" + recipient.accountNumber() + "\",\"amountMinor\":" + amount
                + ",\"signals\":" + signals + (precheckId == null ? "" : ",\"precheckId\":\"" + precheckId + "\"") + "}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body), sender.access())
                .header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    static String status(HttpResponse<String> response) {
        return TransferPrecheckIT.status(response);
    }

    static String reason(HttpResponse<String> response) {
        assertThat(status(response)).isEqualTo("HELD");
        return JsonPath.read(response.body(), "$.hold.reason");
    }

    int prechecks(User user) {
        return jdbc.queryForObject("select count(*) from transfer_precheck where user_id = ?::uuid", Integer.class, user.id());
    }

    long balance(User user) {
        return jdbc.queryForObject("select balance_minor from app_user where id = ?::uuid", Long.class, user.id());
    }

    User newUser() {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        TransferIT.setPin(port, JsonPath.read(response.body(), "$.accessToken"));
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.user.accountNumber"));
    }
}
