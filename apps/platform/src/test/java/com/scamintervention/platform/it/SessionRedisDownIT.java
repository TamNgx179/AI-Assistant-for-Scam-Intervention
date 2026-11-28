package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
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

/** docs/spec.md rule 16 for sessions: without Redis the app still opens a session, signals score nothing, grey is held. */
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
class SessionRedisDownIT {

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
    void withoutRedisASessionOpensSignalsAreAcceptedUnscoredAndAGreyTransferIsHeld() {
        TransferIT.User sender = newUser();
        TransferIT.User recipient = newUser();
        ScriptedAiConfig.SERVICE.mode = Mode.LOW;
        HttpResponse<String> opened = SessionTestSupport.open(port, sender);
        assertThat(opened.statusCode()).as(opened.body()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(opened.body(), "$.sessionId"));
        int scoreBefore = ScriptedAiConfig.SERVICE.scoreCalls.get();
        HttpResponse<String> signalled = SessionTestSupport.signal(port, sender, id, 1, SessionTestSupport.CALL, SessionTestSupport.PASTE);
        assertThat(signalled.statusCode()).as(signalled.body()).isEqualTo(202);
        assertThat(JsonPath.<Boolean>read(signalled.body(), "$.accepted")).isFalse();
        assertThat(JsonPath.<String>read(signalled.body(), "$.risk.level")).isEqualTo("UNKNOWN");
        assertThat(ScriptedAiConfig.SERVICE.scoreCalls.get()).isEqualTo(scoreBefore);
        int assessBefore = ScriptedAiConfig.SERVICE.assessCalls.get();
        HttpResponse<String> held = SessionTestSupport.transferWithSession(port, sender, recipient.username(), id);
        assertThat(held.statusCode()).as(held.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(held.body(), "$.status")).isEqualTo("HELD");
        assertThat(JsonPath.<String>read(held.body(), "$.hold.reason")).isEqualTo("REDIS_DEGRADED");
        assertThat(ScriptedAiConfig.SERVICE.assessCalls.get()).isEqualTo(assessBefore);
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
