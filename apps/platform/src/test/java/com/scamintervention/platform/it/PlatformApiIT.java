package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.scamintervention.platform.features.ai.AiRiskPort;

/** P2 AC-2/AC-4 (health, Flyway) and P3 AC-3 / R-1 (AI port wiring). */
@ApiIntegrationTest
class PlatformApiIT {

    @LocalServerPort
    int serverPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationContext context;

    @Test
    void healthIsUpWithDatabaseRedisAndRabbitOnTheManagementPort() {
        HttpResponse<String> response = Http.send(Http.get(managementPort, "/actuator/health"));

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(JsonPath.<String>read(body, "$.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.db.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.redis.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.rabbit.status")).isEqualTo("UP");
        // show-details: never -> component internals (versions, hosts) are not exposed.
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.components.db")).doesNotContainKey("details");
    }

    @Test
    void actuatorIsNotServedOnThePublicPort() {
        assertThat(managementPort).isNotEqualTo(serverPort);
        HttpResponse<String> response = Http.send(Http.get(serverPort, "/actuator/health"));

        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void flywayBaselineVersionOneIsApplied() {
        Map<String, Object> row = jdbc.queryForMap(
                "select version, success from flyway_schema_history where version = '1'");

        assertThat(row.get("version")).isEqualTo("1");
        assertThat(row.get("success")).isEqualTo(true);
    }

    @Test
    void apiRoleHasTheAiPortOnTheConfiguredChannelEvenWithNoAiServiceRunning() {
        // AC-3 and R-1: nothing listens on the AI target here, yet the context started (lazy channel).
        assertThat(context.getBeansOfType(AiRiskPort.class)).hasSize(1);
        assertThat(context.getEnvironment().getProperty("spring.grpc.client.channel.ai.target"))
                .isEqualTo("static://127.0.0.1:50051");
        // P29 merge: without AI_CHAT_TARGET, AnalyzeConversation uses the same target as the other RPCs.
        assertThat(context.getEnvironment().getProperty("spring.grpc.client.channel.chat-ai.target"))
                .isEqualTo("static://127.0.0.1:50051");
    }
}
