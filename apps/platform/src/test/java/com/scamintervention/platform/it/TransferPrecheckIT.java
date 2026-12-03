package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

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
 * P28a over real HTTP on PostgreSQL and Redis (docs/spec.md rules 61–65): the precheck before the
 * PIN, the refusal while the screen is shared and the hold after a pause.
 * P29 (rules 71-77): the call and "drains the balance" holds are score signals now; the precheck
 * also answers the score level and, for WARN / HIGH, a precheck id (TransferRiskScoreIT goes further).
 */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {"app.transfer.create-per-user=12", "app.ai.circuit-breaker.sliding-window-size=1000"})
class TransferPrecheckIT {

    static final long AMOUNT = 200_000;
    static final String CALM = signals(null, null);
    static final String IN_CALL = signals(true, null);
    static final String SHARED = signals(null, true);

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    record User(String id, String access, String accountNumber, String username) {
    }

    static String signals(Boolean call, Boolean screen) {
        return "{\"msFromOpenToConfirm\":20000,\"accountPasted\":false,\"backgroundCount\":0,\"confirmAttempts\":1"
                + (call == null ? "" : ",\"callActive\":" + call) + (screen == null ? "" : ",\"screenCaptured\":" + screen) + "}";
    }

    @BeforeEach
    void calmAi() {
        ScriptedAiConfig.SERVICE.mode = Mode.LOW;
    }

    // ---- AC-6: an ordinary transfer meets no extra step ----
    @Test
    void aFamiliarRecipientWithCalmSignalsDoesNotPause() {
        User sender = newUser();
        User recipient = newUser();
        assertThat(status(transfer(sender, recipient.accountNumber(), CALM, null))).isEqualTo("RELEASED");
        HttpResponse<String> check = precheck(sender, recipient.accountNumber(), AMOUNT, CALM);
        assertThat(check.statusCode()).as(check.body()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(check.body(), "$.pause")).isFalse();
        assertThat(JsonPath.<List<String>>read(check.body(), "$.reasons")).isEmpty();
        assertThat(JsonPath.<String>read(check.body(), "$.level")).isEqualTo("NONE");
        assertThat(JsonPath.<Object>read(check.body(), "$.precheckId")).isNull();
        assertThat(prechecks(sender)).isZero();
        assertThat(status(transfer(sender, recipient.accountNumber(), CALM, null))).isEqualTo("RELEASED");
    }

    // ---- AC-3 (P28a) and P29 AC-2: a call with a new recipient warns; only the precheck is written ----
    @Test
    void aCallWithANewRecipientWarnsWithTheCallQuestionAndWritesOnlyThePrecheck() {
        User sender = newUser();
        User recipient = newUser();
        int before = transfers(sender);
        HttpResponse<String> check = precheck(sender, recipient.username(), AMOUNT, IN_CALL);
        assertThat(check.statusCode()).as(check.body()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(check.body(), "$.pause")).isTrue();
        assertThat(JsonPath.<List<String>>read(check.body(), "$.reasons")).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(JsonPath.<String>read(check.body(), "$.question.id")).isEqualTo("CALL_GUIDANCE");
        assertThat(JsonPath.<String>read(check.body(), "$.level")).isEqualTo("WARN");
        assertThat(JsonPath.<Double>read(check.body(), "$.score")).isEqualTo(0.43);
        assertThat(JsonPath.<List<String>>read(check.body(), "$.topReasons")).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(JsonPath.<String>read(check.body(), "$.precheckId")).isNotBlank();
        assertThat(check.body()).doesNotContain("CALL_ACTIVE_NEW_RECIPIENT", "CALL_NEW_RECIPIENT", "drains", "1.2", "weight");
        assertThat(transfers(sender)).isEqualTo(before);
        assertThat(prechecks(sender)).isEqualTo(1);
        assertThat(balance(sender)).isEqualTo(50_000_000);
        // The same transfer created without the assistant chat is held by the score.
        HttpResponse<String> created = transfer(sender, recipient.accountNumber(), IN_CALL, null);
        assertThat(status(created)).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(created.body(), "$.lane")).isEqualTo("GREY");
        assertThat(JsonPath.<String>read(created.body(), "$.hold.reason")).isEqualTo("RISK_SCORE_WARN");
    }

    // ---- AC-1: refused while the screen is shared, on both endpoints, before anything is written ----
    @Test
    void aSharedScreenIsRefusedOnPrecheckAndOnCreate() {
        User sender = newUser();
        User recipient = newUser();
        int before = transfers(sender);
        assertProblem(precheck(sender, recipient.accountNumber(), AMOUNT, SHARED), 409, "SCREEN_SHARED_AT_CONFIRM");
        assertProblem(transfer(sender, recipient.accountNumber(), SHARED, null), 409, "SCREEN_SHARED_AT_CONFIRM");
        assertThat(transfers(sender)).isEqualTo(before);
        assertThat(balance(sender)).isEqualTo(50_000_000);
        // AC-2: once sharing stops the same transfer goes through the normal lanes.
        assertThat(status(transfer(sender, recipient.accountNumber(), signals(null, false), null))).isIn("RELEASED", "HELD");
    }

    // ---- AC-5: a transfer confirmed after the pause is held even where it would have been green ----
    @Test
    void aTransferAfterThePauseIsHeldEvenForAFamiliarRecipient() {
        User sender = newUser();
        User recipient = newUser();
        assertThat(status(transfer(sender, recipient.accountNumber(), CALM, null))).isEqualTo("RELEASED");
        HttpResponse<String> paused = transfer(sender, recipient.accountNumber(), CALM, "NO");
        assertThat(status(paused)).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(paused.body(), "$.lane")).isEqualTo("RED");
        assertThat(balance(sender)).isEqualTo(50_000_000 - AMOUNT);
        assertProblem(transfer(sender, recipient.accountNumber(), CALM, "MAYBE"), 400, "VALIDATION_FAILED");
    }

    // ---- DRAINS_BALANCE is a score signal (P29): alone with a new recipient it is NONE, with a call HIGH ----
    @Test
    void sendingMostOfTheBalanceCountsInTheScore() {
        User sender = newUser();
        User recipient = newUser();
        HttpResponse<String> alone = precheck(sender, recipient.accountNumber(), 40_000_000, CALM);
        assertThat(JsonPath.<Boolean>read(alone.body(), "$.pause")).as(alone.body()).isFalse();
        assertThat(JsonPath.<String>read(alone.body(), "$.level")).isEqualTo("NONE");
        HttpResponse<String> inCall = precheck(sender, recipient.accountNumber(), 40_000_000, IN_CALL);
        assertThat(JsonPath.<Boolean>read(inCall.body(), "$.pause")).as(inCall.body()).isTrue();
        assertThat(JsonPath.<String>read(inCall.body(), "$.level")).isEqualTo("HIGH");
        assertThat(JsonPath.<List<String>>read(inCall.body(), "$.topReasons")).containsExactly("DRAINS_BALANCE", "CALL_ACTIVE");
        assertThat(JsonPath.<List<String>>read(inCall.body(), "$.reasons")).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(JsonPath.<String>read(inCall.body(), "$.question.id")).isEqualTo("CALL_GUIDANCE");
    }

    // ---- EC-6: each flag switches its own part off ----
    @Test
    void theFlagsSwitchThePauseAndTheScreenRefusalOff() {
        User sender = newUser();
        User recipient = newUser();
        String admin = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE))).body(), "$.accessToken");
        flag(admin, "PAUSE_CHECK", false);
        flag(admin, "SIGNAL_SCREEN_CAPTURE", false);
        try {
            HttpResponse<String> check = precheck(sender, recipient.accountNumber(), AMOUNT, signals(true, true));
            assertThat(check.statusCode()).as(check.body()).isEqualTo(200);
            assertThat(JsonPath.<Boolean>read(check.body(), "$.pause")).isFalse();
        } finally {
            flag(admin, "PAUSE_CHECK", true);
            flag(admin, "SIGNAL_SCREEN_CAPTURE", true);
        }
        assertProblem(precheck(sender, recipient.accountNumber(), AMOUNT, SHARED), 409, "SCREEN_SHARED_AT_CONFIRM");
    }

    // ---- the same refusals as a new transfer ----
    @Test
    void precheckValidatesLikeCreate() {
        User sender = newUser();
        assertProblem(precheck(sender, sender.accountNumber(), AMOUNT, CALM), 400, "TRANSFER_TO_SELF");
        assertProblem(precheck(sender, newUser().accountNumber(), 999, CALM), 400, "AMOUNT_OUT_OF_RANGE");
        HttpResponse<String> anonymous = Http.send(Http.postJson(port, "/v1/transfers/precheck", body("x", AMOUNT, CALM)));
        assertThat(anonymous.statusCode()).isEqualTo(401);
    }

    HttpResponse<String> precheck(User sender, String recipient, long amount, String signals) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers/precheck", body(recipient, amount, signals)), sender.access()));
    }

    HttpResponse<String> transfer(User sender, String recipient, String signals, String pauseAnswer) {
        String body = "{\"pin\":\"739184\",\"recipient\":\"" + recipient + "\",\"amountMinor\":" + AMOUNT + ",\"signals\":" + signals
                + (pauseAnswer == null ? "" : ",\"pauseAnswer\":\"" + pauseAnswer + "\"") + "}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body), sender.access())
                .header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    static String body(String recipient, long amount, String signals) {
        return "{\"recipient\":\"" + recipient + "\",\"amountMinor\":" + amount + ",\"signals\":" + signals + "}";
    }

    static String status(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
        return JsonPath.read(response.body(), "$.status");
    }

    int prechecks(User user) {
        return jdbc.queryForObject("select count(*) from transfer_precheck where user_id = ?::uuid", Integer.class, user.id());
    }

    int transfers(User user) {
        return jdbc.queryForObject("select count(*) from transfer where user_id = ?::uuid", Integer.class, user.id());
    }

    long balance(User user) {
        return jdbc.queryForObject("select balance_minor from app_user where id = ?::uuid", Long.class, user.id());
    }

    void flag(String admin, String key, boolean enabled) {
        HttpResponse<String> list = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), admin));
        List<Integer> versions = JsonPath.read(list.body(), "$[?(@.key == '" + key + "')].version");
        String json = "{\"enabled\":" + enabled + ",\"expectedVersion\":" + versions.get(0) + ",\"reason\":\"precheck test\"}";
        HttpResponse<String> changed = Http.send(Http.bearer(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/admin/feature-flags/" + key))
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(json)), admin));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
    }

    User newUser() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + username + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        TransferIT.setPin(port, JsonPath.read(response.body(), "$.accessToken"));
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.user.accountNumber"), username);
    }
}
