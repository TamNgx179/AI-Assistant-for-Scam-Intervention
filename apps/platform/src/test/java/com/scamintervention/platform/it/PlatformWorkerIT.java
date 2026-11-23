package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** AC-3 and EC-4: the worker role serves only Actuator on its one port and never migrates. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {TestProperties.POSTGRES_PASSWORD, TestProperties.REDIS_PASSWORD, TestProperties.RABBITMQ_PASSWORD})
@ActiveProfiles("worker")
@Import(TestcontainersConfiguration.class)
class PlatformWorkerIT {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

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
        // ProbeController is @Profile("api"): even if imported it must not exist here.
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/ok"));

        assertThat(response.statusCode()).isEqualTo(404);
    }
}
