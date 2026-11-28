package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static com.scamintervention.platform.it.SessionTestSupport.SCREEN;
import static com.scamintervention.platform.it.SessionTestSupport.await;
import static com.scamintervention.platform.it.SessionTestSupport.openId;
import static com.scamintervention.platform.it.SessionTestSupport.signal;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.ScriptedAiConfig.SessionMode;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** Rate limits, the per-session cap and the bounded executor, with small limits so they can be reached. */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@DirtiesContext
@TestPropertySource(properties = {
    "app.session.open-per-user-per-minute=3",
    "app.session.batches-per-session-per-minute=6",
    "app.session.max-scores-per-session=2",
    "app.session.score-debounce=100ms",
    "app.session.executor-threads=1",
    "app.session.executor-queue=1"
})
class SessionLimitsIT {

    @LocalServerPort
    int port;
    @Autowired
    MeterRegistry meters;
    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void calmAi() {
        ScriptedAiConfig.SERVICE.sessionMode = SessionMode.LOW;
    }

    @Test
    void theFourthOpenInAMinuteAndTheSeventhBatchOfASessionAreRateLimited() {
        TransferIT.User user = newUser();
        UUID first = openId(port, user);
        openId(port, user);
        openId(port, user);
        HttpResponse<String> fourth = SessionTestSupport.open(port, user);
        assertProblem(fourth, 429, "RATE_LIMITED");
        assertThat(fourth.headers().firstValue("Retry-After")).isPresent();
        for (int seq = 1; seq <= 6; seq++) {
            assertThat(signal(port, user, first, seq, SCREEN).statusCode()).isEqualTo(202);
        }
        assertProblem(signal(port, user, first, 7, SCREEN), 429, "RATE_LIMITED");
    }

    @Test
    void aForeignUserBurnsOnlyTheirOwnBucketNotTheOwnersSession() {
        TransferIT.User owner = newUser();
        TransferIT.User intruder = newUser();
        UUID id = openId(port, owner);
        for (int seq = 1; seq <= 8; seq++) {
            signal(port, intruder, id, seq, SCREEN);
        }
        assertThat(signal(port, owner, id, 1, SCREEN).statusCode()).as("the owner's bucket is untouched").isEqualTo(202);
    }

    @Test
    void aSessionIsScoredAtMostMaxScoresTimesEvenWhenBatchesKeepComing() throws Exception {
        TransferIT.User user = newUser();
        UUID id = openId(port, user);
        int before = ScriptedAiConfig.SERVICE.scoreCalls.get();
        for (int seq = 1; seq <= 5; seq++) {
            signal(port, user, id, seq, SCREEN);
            Thread.sleep(150);
        }
        Thread.sleep(300);
        assertThat(ScriptedAiConfig.SERVICE.scoreCalls.get() - before).isEqualTo(2);
    }

    @Test
    void whenTheExecutorIsFullJobsAreDroppedAndEveryBatchStillAnswers202() throws Exception {
        ScriptedAiConfig.SERVICE.sessionMode = SessionMode.SLOW;
        ScriptedAiConfig.SERVICE.slowMillis = 1500;
        double droppedBefore = counter("session_scoring_dropped_total");
        List<HttpResponse<String>> responses = new ArrayList<>();
        List<UUID> sessions = new ArrayList<>();
        List<TransferIT.User> users = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            TransferIT.User user = newUser();
            users.add(user);
            sessions.add(openId(port, user));
        }
        // 1 thread + 1 queue place = 2 jobs can be held; the batches below arrive within one AI call, so the rest are dropped
        for (int i = 0; i < 6; i++) {
            responses.add(signal(port, users.get(i), sessions.get(i), 1, SCREEN));
        }
        for (HttpResponse<String> response : responses) {
            assertThat(response.statusCode()).isEqualTo(202);
            assertThat(JsonPath.<Boolean>read(response.body(), "$.accepted")).isTrue();
        }
        assertThat(counter("session_scoring_dropped_total") - droppedBefore).isGreaterThanOrEqualTo(3);
        // a dropped job gave its slot back: a later batch can still get the session scored
        ScriptedAiConfig.SERVICE.sessionMode = SessionMode.LOW;
        Thread.sleep(2500);
        long seq = 2;
        for (int round = 0; round < 10 && sessions.stream().anyMatch(id -> !Boolean.TRUE.equals(redis.hasKey("risk:" + id))); round++) {
            for (int i = 0; i < 6; i++) {
                if (!Boolean.TRUE.equals(redis.hasKey("risk:" + sessions.get(i)))) {
                    signal(port, users.get(i), sessions.get(i), seq, SCREEN);
                }
            }
            seq++;
            Thread.sleep(300);
        }
        assertThat(sessions).allMatch(id -> Boolean.TRUE.equals(redis.hasKey("risk:" + id)));
    }

    private double counter(String name) {
        var counter = meters.find(name).counter();
        return counter == null ? 0 : counter.count();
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
}
