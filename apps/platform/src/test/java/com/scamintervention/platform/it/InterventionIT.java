package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;
import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.DialogueMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {"app.transfer.create-per-user=500", "app.transfer.answers-per-user=500",
        "app.ai.circuit-breaker.sliding-window-size=1000"})
class InterventionIT {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    private TransferIT helper;

    @BeforeEach void setup() {
        helper = new TransferIT();
        helper.port = port;
        helper.jdbc = jdbc;
        ScriptedAiConfig.SERVICE.mode = ScriptedAiConfig.Mode.MEDIUM_WITH_QUESTION;
        ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.AUTO;
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 0;
    }

    record Held(TransferIT.User sender, TransferIT.User recipient, String id, long version) { }

    Held held() { return held(helper.newUser(), helper.newUser()); }

    Held held(TransferIT.User sender, TransferIT.User recipient) {
        var response = helper.transfer(sender, UUID.randomUUID(), recipient.username(), TransferIT.AMOUNT, TransferIT.CALM, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("HELD");
        assertThat(JsonPath.<Integer>read(response.body(), "$.intervention.turn.seq")).isEqualTo(1);
        return new Held(sender, recipient, JsonPath.read(response.body(), "$.id"),
                ((Number) JsonPath.read(response.body(), "$.version")).longValue());
    }

    HttpResponse<String> post(TransferIT.User user, String path, String body) {
        return Http.send(Http.authedPostJson(port, user.access(), path, body));
    }

    HttpResponse<String> answer(Held h, int seq) {
        return post(h.sender(), "/v1/transfers/" + h.id() + "/answers",
                "{\"turnSeq\":" + seq + ",\"answer\":\"I independently verified the recipient\"}");
    }

    HttpResponse<String> release(Held h) {
        return post(h.sender(), "/v1/transfers/" + h.id() + "/release",
                "{\"expectedVersion\":" + h.version() + ",\"pin\":\"739184\"}");
    }

    HttpResponse<String> cancel(Held h) {
        return post(h.sender(), "/v1/transfers/" + h.id() + "/cancel", "{\"expectedVersion\":" + h.version() + "}");
    }

    void approve(Held h) {
        jdbc.update("update intervention set status = 'CLOSED', recommendation = 'RELEASE_OK', "
                + "close_reason = 'AI', closed_at = now() where transfer_id = ?::uuid", h.id());
    }

    @Test void aiDialogueClosesAndReleasesExactlyOnceWithLedgerAndPushes() {
        Held h = held();
        assertThat(JsonPath.<Integer>read(answer(h, 1).body(), "$.intervention.turn.seq")).isEqualTo(2);
        var closed = answer(h, 2);
        assertThat(closed.statusCode()).as(closed.body()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(closed.body(), "$.intervention.canRelease")).isTrue();
        assertThat(JsonPath.<String>read(closed.body(), "$.intervention.recommendation")).isEqualTo("RELEASE_OK");
        assertProblem(answer(h, 1), 409, "INTERVENTION_CLOSED");
        assertThat(answer(h, 2).body()).isEqualTo(closed.body());
        var released = release(h);
        assertThat(released.statusCode()).as(released.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(released.body(), "$.status")).isEqualTo("RELEASED");
        assertThat(release(h).statusCode()).isEqualTo(200);
        assertThat(helper.balance(h.sender())).isEqualTo(50_000_000 - TransferIT.AMOUNT);
        assertThat(helper.balance(h.recipient())).isEqualTo(50_000_000 + TransferIT.AMOUNT);
        assertThat(ledgerCount(h)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where type = 'TRANSFER_RELEASED' "
                + "and payload->>'userId' = ?", Integer.class, h.sender().id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where type = 'intervention.closed' "
                + "and payload->>'transferId' = ?", Integer.class, h.id())).isEqualTo(1);
    }

    // P21 AC-6 / AC-7: the sender sees the answered turns oldest first; the AI gets the hold reason
    @Test void senderSeesAnsweredTurnsAndConverseCarriesTheHoldReason() {
        Held h = held();
        var first = Http.send(Http.bearer(Http.get(port, "/v1/transfers/" + h.id()), h.sender().access()));
        assertThat(JsonPath.<java.util.List<?>>read(first.body(), "$.intervention.turns")).isEmpty();

        var next = answer(h, 1);
        assertThat(next.statusCode()).as(next.body()).isEqualTo(200);
        String reason = jdbc.queryForObject("select hold_reason from transfer where id=?::uuid", String.class, h.id());
        assertThat(ScriptedAiConfig.SERVICE.lastConverse.get().getHoldReason()).isEqualTo(reason).isNotBlank();
        assertThat(ScriptedAiConfig.SERVICE.lastConverse.get().getTransferId()).isEqualTo(h.id());
        assertThat(JsonPath.<Integer>read(next.body(), "$.intervention.turns.length()")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(next.body(), "$.intervention.turns[0].seq")).isEqualTo(1);
        assertThat(JsonPath.<String>read(next.body(), "$.intervention.turns[0].answer")).isEqualTo("I independently verified the recipient");
        assertThat(JsonPath.<String>read(next.body(), "$.intervention.turns[0].question")).isNotBlank();
        assertThat(JsonPath.<Integer>read(next.body(), "$.intervention.turn.seq")).isEqualTo(2);

        var closed = answer(h, 2);
        assertThat(JsonPath.<Integer>read(closed.body(), "$.intervention.turns.length()")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(closed.body(), "$.intervention.turns[1].seq")).isEqualTo(2);

        // Once released the recipient can read the transfer, but never the dialogue; a stranger gets 404.
        assertThat(release(h).statusCode()).isEqualTo(200);
        var recipientView = Http.send(Http.bearer(Http.get(port, "/v1/transfers/" + h.id()), h.recipient().access()));
        assertThat(recipientView.statusCode()).as(recipientView.body()).isEqualTo(200);
        assertThat(recipientView.body()).doesNotContain("turns").doesNotContain("I independently verified");
        var stranger = Http.send(Http.bearer(Http.get(port, "/v1/transfers/" + h.id()), helper.newUser().access()));
        assertThat(stranger.statusCode()).isEqualTo(404);
    }

    @Test void denialUnsureAndOpenDialogueCannotReleaseButCancelNeedsNoPin() {
        for (DialogueMode mode : new DialogueMode[]{DialogueMode.CANCEL, DialogueMode.UNSURE}) {
            Held h = held();
            assertProblem(release(h), 409, "RELEASE_NOT_ALLOWED");
            ScriptedAiConfig.SERVICE.dialogueMode = mode;
            assertThat(answer(h, 1).statusCode()).isEqualTo(200);
            assertProblem(release(h), 409, "RELEASE_NOT_ALLOWED");
            assertThat(cancel(h).statusCode()).isEqualTo(200);
            assertThat(cancel(h).statusCode()).isEqualTo(200);
            assertThat(ledgerCount(h)).isZero();
            assertThat(helper.balance(h.sender())).isEqualTo(50_000_000);
            assertThat(jdbc.queryForObject("select count(*) from outbox_event where type='transfer.cancelled' "
                    + "and payload->>'transferId'=? and payload->'payload'->>'reason'='USER'", Integer.class, h.id())).isEqualTo(1);
        }
    }

    @Test void sixthAnswerEndsAnUnresolvedDialogueWithoutSeventhTurn() {
        Held h = held();
        ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.NEXT;
        for (int i = 1; i <= 6; i++) assertThat(answer(h, i).statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(helper.get(h.sender(), "/v1/transfers/" + h.id()).body(),
                "$.intervention.recommendation")).isEqualTo("UNSURE");
        assertThat(jdbc.queryForObject("select max(seq) from dialogue_turn where transfer_id=?::uuid", Integer.class, h.id())).isEqualTo(6);
        assertProblem(release(h), 409, "RELEASE_NOT_ALLOWED");
    }

    @Test void errorsAndMalformedAiSwitchPermanentlyToScriptedAndRequireTheDelay() {
        for (DialogueMode mode : new DialogueMode[]{DialogueMode.ERROR, DialogueMode.INVALID}) {
            ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.AUTO;
            Held h = held();
            assertThat(answer(h, 1).statusCode()).isEqualTo(200);
            ScriptedAiConfig.SERVICE.dialogueMode = mode;
            var fallback = answer(h, 2);
            assertThat(JsonPath.<String>read(fallback.body(), "$.intervention.mode")).isEqualTo("SCRIPTED");
            int calls = ScriptedAiConfig.SERVICE.converseCalls.get();
            ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.RELEASE;
            assertThat(answer(h, 3).statusCode()).isEqualTo(200);
            assertThat(answer(h, 4).statusCode()).isEqualTo(200);
            assertThat(ScriptedAiConfig.SERVICE.converseCalls.get()).isEqualTo(calls);
            assertProblem(release(h), 409, "RELEASE_NOT_ALLOWED");
            jdbc.update("update transfer set decided_at=now()-interval '61 seconds' where id=?::uuid", h.id());
            assertThat(release(h).statusCode()).isEqualTo(200);
        }
    }

    @Test void duplicatesAndTenConcurrentAnswersCallAiOnlyOnce() throws Exception {
        Held h = held();
        assertProblem(answer(h, 3), 409, "TURN_OUT_OF_ORDER");
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 400;
        int before = ScriptedAiConfig.SERVICE.converseCalls.get();
        var responses = TransferIT.parallel(10, () -> answer(h, 1));
        assertThat(ScriptedAiConfig.SERVICE.converseCalls.get()).isEqualTo(before + 1);
        for (var response : responses) assertThat(response.statusCode()).as(response.body()).isIn(200, 409);
        String result = responses.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow().body();
        assertThat(answer(h, 1).body()).isEqualTo(result);
        assertThat(ScriptedAiConfig.SERVICE.converseCalls.get()).isEqualTo(before + 1);
    }

    @Test void converseDeadlineSwitchesToScriptedAndLastTurnFailureClosesUnsure() {
        Held h = held();
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 4500;
        var fallback = answer(h, 1);
        assertThat(fallback.statusCode()).as(fallback.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(fallback.body(), "$.intervention.mode")).isEqualTo("SCRIPTED");
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 0;
        Held late = held();
        ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.NEXT;
        for (int i = 1; i < 6; i++) assertThat(answer(late, i).statusCode()).isEqualTo(200);
        ScriptedAiConfig.SERVICE.dialogueMode = DialogueMode.ERROR;
        var last = answer(late, 6);
        assertThat(JsonPath.<String>read(last.body(), "$.intervention.recommendation")).isEqualTo("UNSURE");
        assertProblem(release(late), 409, "RELEASE_NOT_ALLOWED");
    }

    @Test void claimsCanBeReclaimedButTheOldOwnerCannotFinalize() throws Exception {
        Held h = held();
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 700;
        int before = ScriptedAiConfig.SERVICE.converseCalls.get();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var old = pool.submit(() -> answer(h, 1));
            assertThat(SessionTestSupport.await(() -> ScriptedAiConfig.SERVICE.converseCalls.get() > before, 3000)).isTrue();
            jdbc.update("update dialogue_turn set claimed_at=now()-interval '11 seconds' where transfer_id=?::uuid and seq=1", h.id());
            var current = pool.submit(() -> answer(h, 1));
            assertThat(current.get().statusCode()).isEqualTo(200);
            assertThat(old.get().statusCode()).isEqualTo(409);
        }
        assertThat(jdbc.queryForObject("select count(*) from dialogue_turn where transfer_id=?::uuid and seq=2", Integer.class, h.id())).isEqualTo(1);
    }

    @Test void cancelDuringConverseLeavesNoNewTurnAndCannotMoveMoney() throws Exception {
        Held h = held();
        ScriptedAiConfig.SERVICE.dialogueDelayMillis = 500;
        int before = ScriptedAiConfig.SERVICE.converseCalls.get();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var inFlight = pool.submit(() -> answer(h, 1));
            assertThat(SessionTestSupport.await(() -> ScriptedAiConfig.SERVICE.converseCalls.get() > before, 3000)).isTrue();
            assertThat(cancel(h).statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(inFlight.get().body(), "$.status")).isEqualTo("CANCELLED");
        }
        assertThat(ledgerCount(h)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from dialogue_turn where transfer_id=?::uuid", Integer.class, h.id())).isEqualTo(1);
    }

    @Test void fiftyReleaseCancelRacesKeepStateMoneyAndLedgerConsistent() throws Exception {
        var sender = helper.newUser();
        var recipient = helper.newUser();
        int releases = 0;
        for (int i = 0; i < 50; i++) {
            Held h = held(sender, recipient);
            approve(h);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var release = pool.submit(() -> release(h));
                var cancel = pool.submit(() -> cancel(h));
                assertThat(release.get().statusCode()).isIn(200, 409);
                assertThat(cancel.get().statusCode()).isIn(200, 409);
            }
            String state = jdbc.queryForObject("select status from transfer where id=?::uuid", String.class, h.id());
            if ("RELEASED".equals(state)) { releases++; assertThat(ledgerCount(h)).isEqualTo(2); }
            else { assertThat(state).isEqualTo("CANCELLED"); assertThat(ledgerCount(h)).isZero(); }
        }
        assertThat(helper.balance(sender)).isEqualTo(50_000_000 - releases * TransferIT.AMOUNT);
        assertThat(helper.balance(recipient)).isEqualTo(50_000_000 + releases * TransferIT.AMOUNT);
    }

    @Test void concurrentReleasesDebitOnlyOnce() throws Exception {
        Held h = held();
        approve(h);
        for (var response : TransferIT.parallel(2, () -> release(h))) assertThat(response.statusCode()).isIn(200, 409);
        assertThat(ledgerCount(h)).isEqualTo(2);
        assertThat(helper.balance(h.sender())).isEqualTo(50_000_000 - TransferIT.AMOUNT);
    }

    @Test void expiryVersionBalanceAndDeletedRecipientAreCheckedBeforeMoneyMoves() {
        Held stale = held(); approve(stale);
        assertProblem(post(stale.sender(), "/v1/transfers/" + stale.id() + "/release",
                "{\"expectedVersion\":999,\"pin\":\"739184\"}"), 409, "VERSION_CONFLICT");
        Held expired = held(); approve(expired);
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?::uuid", expired.id());
        assertProblem(release(expired), 409, "HOLD_EXPIRED");
        assertThat(cancel(expired).statusCode()).isEqualTo(200);
        Held poor = held(); approve(poor);
        jdbc.update("update app_user set balance_minor=0 where id=?::uuid", poor.sender().id());
        assertProblem(release(poor), 422, "INSUFFICIENT_BALANCE");
        assertThat(ledgerCount(poor)).isZero();
        assertThat(jdbc.queryForObject("select status from transfer where id=?::uuid", String.class, poor.id())).isEqualTo("HELD");
        jdbc.update("update app_user set balance_minor=50000000 where id=?::uuid", poor.sender().id());
        assertThat(release(poor).statusCode()).isEqualTo(200);
        assertThat(ledgerCount(poor)).isEqualTo(2);
        Held deleted = held(); approve(deleted);
        jdbc.update("delete from app_user where id=?::uuid", deleted.recipient().id());
        assertProblem(release(deleted), 409, "RECIPIENT_UNAVAILABLE");
        assertThat(cancel(deleted).statusCode()).isEqualTo(200);
    }

    @Test void rejectsInvalidAnswersForeignOwnersRolesAndQuotaWithoutLeakingContent() {
        Held h = held();
        for (String answer : new String[]{"   ", "x".repeat(501)}) {
            assertProblem(post(h.sender(), "/v1/transfers/" + h.id() + "/answers",
                    "{\"turnSeq\":1,\"answer\":\"" + answer + "\"}"), 400, "VALIDATION_FAILED");
        }
        var other = helper.newUser();
        var reviewerLogin = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        var reviewer = new TransferIT.User("", JsonPath.read(reviewerLogin.body(), "$.accessToken"), "", "");
        for (String endpoint : new String[]{"answers", "release", "cancel"}) {
            String body = switch (endpoint) {
                case "answers" -> "{\"turnSeq\":1,\"answer\":\"private-answer-marker\"}";
                case "release" -> "{\"expectedVersion\":1,\"pin\":\"739184\"}";
                default -> "{\"expectedVersion\":1}";
            };
            assertProblem(post(other, "/v1/transfers/" + h.id() + "/" + endpoint, body), 404, "TRANSFER_NOT_FOUND");
            assertProblem(post(h.sender(), "/v1/transfers/" + UUID.randomUUID() + "/" + endpoint, body), 404, "TRANSFER_NOT_FOUND");
            assertProblem(post(reviewer, "/v1/transfers/" + h.id() + "/" + endpoint, body), 403, "FORBIDDEN");
            assertThat(Http.send(Http.postJson(port, "/v1/transfers/" + h.id() + "/" + endpoint, body)).statusCode()).isEqualTo(401);
        }
        redis.opsForValue().set("rl:answers:" + RedisRateLimiter.hash(h.sender().id()), "500", Duration.ofMinutes(1));
        assertProblem(answer(h, 1), 429, "RATE_LIMITED");
        assertThat(jdbc.queryForObject("select answer is null from dialogue_turn where transfer_id=?::uuid and seq=1", Boolean.class, h.id())).isTrue();
        assertThat(jdbc.queryForList("select payload::text from outbox_event where payload->>'transferId'=?", String.class, h.id())
                .toString()).doesNotContain("739184", "private-answer-marker");
    }

    private int ledgerCount(Held h) {
        return jdbc.queryForObject("select count(*) from ledger_entry where transfer_id=?::uuid", Integer.class, h.id());
    }
}
