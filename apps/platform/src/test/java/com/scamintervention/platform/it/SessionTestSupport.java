package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import com.jayway.jsonpath.JsonPath;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Calls and Redis peeking shared by the session integration tests. */
final class SessionTestSupport {

    static final String PASTE = "{\"type\":\"field_paste\",\"atMs\":1000,\"values\":{\"len\":10}}";
    static final String SCREEN = "{\"type\":\"screen_view\",\"atMs\":500,\"values\":{}}";
    static final String CALL = "{\"type\":\"call_active\",\"atMs\":900,\"values\":{}}";

    private SessionTestSupport() {
    }

    static HttpResponse<String> open(int port, TransferIT.User user) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/sessions", "{}"), user.access()));
    }

    static UUID openId(int port, TransferIT.User user) {
        HttpResponse<String> response = open(port, user);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JsonPath.read(response.body(), "$.sessionId"));
    }

    static HttpResponse<String> signal(int port, TransferIT.User user, UUID session, long seq, String... events) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/sessions/" + session + "/signals",
                "{\"seq\":" + seq + ",\"events\":[" + String.join(",", events) + "]}"), user.access()));
    }

    static HttpResponse<String> transferWithSession(int port, TransferIT.User sender, String recipient, UUID session) {
        String body = TransferIT.body(recipient, TransferIT.AMOUNT, TransferIT.CALM, null);
        if (session != null) {
            body = "{\"sessionId\":\"" + session + "\"," + body.substring(1);
        }
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", body), sender.access())
                .header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    /** Writes a score straight into Redis so lane tests do not depend on timing. */
    static void plant(StringRedisTemplate redis, UUID session, String level, boolean interrupt, String question,
            long ageMs, long seq, long strongSeq) {
        String json = "{\"level\":\"" + level + "\",\"signals\":[],\"interrupt\":" + interrupt + ",\"question\":"
                + (question == null ? "null" : "\"" + question + "\"") + ",\"scoredAt\":" + (System.currentTimeMillis() - ageMs)
                + ",\"seq\":" + seq + "}";
        redis.opsForValue().set("risk:" + session, json);
        redis.opsForHash().put("sess:" + session, "strongSeq", Long.toString(strongSeq));
    }

    static boolean await(BooleanSupplier condition, long millis) throws InterruptedException {
        long until = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < until) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(25);
        }
        return condition.getAsBoolean();
    }
}
