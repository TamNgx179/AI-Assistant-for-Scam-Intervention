package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/** AC-6, AC-7, EC-5, R-1, R-2: every error is problem+json with a stable code and the correlation id. */
@ApiIntegrationTest
class ProblemDetailsIT {

    @LocalServerPort
    int port;

    @Test
    void unknownPathIsNotFoundProblemCarryingTheCorrelationId() {
        HttpResponse<String> response =
                Http.send(Http.get(port, "/v1/does-not-exist").header("X-Request-Id", "trace-404"));

        assertProblem(response, 404, "NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isEqualTo("trace-404");
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("trace-404");
    }

    @Test
    void beanValidationFailureListsEachInvalidField() {
        HttpResponse<String> response =
                Http.send(Http.postJson(port, "/test-probe/echo", "{\"name\":\"\",\"amount\":-5}"));

        assertProblem(response, 400, "VALIDATION_FAILED");
        List<String> fields = JsonPath.read(response.body(), "$.errors[*].field");
        assertThat(fields).containsExactlyInAnyOrder("name", "amount");
    }

    @Test
    void validBodyPassesThrough() {
        HttpResponse<String> response =
                Http.send(Http.postJson(port, "/test-probe/echo", "{\"name\":\"a\",\"amount\":5}"));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void malformedJsonIsMalformedRequest() {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/test-probe/echo", "{not json"));

        assertProblem(response, 400, "MALFORMED_REQUEST");
    }

    @Test
    void wrongMethodIsMethodNotAllowed() {
        HttpRequest.Builder delete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/test-probe/ok")).DELETE();

        assertProblem(Http.send(delete), 405, "METHOD_NOT_ALLOWED");
    }

    @Test
    void unexpectedExceptionIsInternalErrorWithoutLeakingItsMessage() {
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/boom").header("X-Request-Id", "trace-500"));

        assertProblem(response, 500, "INTERNAL_ERROR");
        assertThat(response.body())
                .doesNotContain("internal-secret-detail")
                .doesNotContain("10.0.0.5")
                .doesNotContain("IllegalStateException");
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isEqualTo("An unexpected error occurred.");
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isEqualTo("trace-500");
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isNotBlank();
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isNotBlank();
    }
}
