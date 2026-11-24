package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.AiRiskPort;
import org.springframework.test.context.ActiveProfiles;

/** AC-3 and EC-4: the worker role serves only Actuator on its one port and never migrates. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET})
@ActiveProfiles("worker")
@Import(TestcontainersConfiguration.class)
class PlatformWorkerIT {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationContext context;

    @Autowired
    com.scamintervention.platform.common.security.JwtService jwt;

    @Test
    void healthIsUpOnTheSinglePort() {
        HttpResponse<String> response = Http.send(Http.get(port, "/actuator/health"));

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(JsonPath.<String>read(body, "$.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.db.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.redis.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.rabbit.status")).isEqualTo("UP");
    }

    @Test
    void workerDoesNotRunMigrations() {
        String table = jdbc.queryForObject("select to_regclass('public.flyway_schema_history')::text", String.class);

        assertThat(table).isNull();
    }

    @Test
    void workerServesNoProbeOrBusinessEndpoint() {
        // ProbeController is @Profile("api"): it must not exist here, even for a valid token.
        assertThat(Http.send(Http.get(port, "/test-probe/ok")).statusCode()).as("no token").isEqualTo(401);
        String token = jwt.issue(java.util.UUID.randomUUID(), com.scamintervention.platform.common.security.Role.USER).value();

        assertThat(Http.send(Http.bearer(Http.get(port, "/test-probe/ok"), token)).statusCode()).isEqualTo(404);
    }

    @Test
    void healthNeedsNoTokenOnTheWorker() {
        // P4 R-2: Spring Security is active in every role, but health stays public.
        assertThat(Http.send(Http.get(port, "/actuator/health")).statusCode()).isEqualTo(200);
        assertThat(Http.send(Http.get(port, "/actuator/env")).statusCode()).isIn(401, 404);
    }

    @Test
    void workerHasNoAiBeanButStillValidatesAppProperties() {
        // P3 AC-3: the worker never calls the AI. R-3: app.* is bound and validated in every role.
        assertThat(context.getBeansOfType(AiRiskPort.class)).isEmpty();
        assertThat(context.getBean(AppProperties.class).ai().bulkhead().maxConcurrentCalls()).isEqualTo(20);
    }
}
