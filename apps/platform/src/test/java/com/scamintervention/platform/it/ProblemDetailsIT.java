package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;

import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/** AC-6, AC-7, EC-5, R-1, R-2: every error is problem+json with a stable code and the correlation id. */
@ApiIntegrationTest
class ProblemDetailsIT {

    @LocalServerPort
    int port;

    @Autowired
    JwtService jwt;

    /** A valid USER access token: these routes now require authentication (P4). */
    private String token() {
        return jwt.issue(UUID.randomUUID(), Role.USER).value();
    }

    @Test
    void unknownPathIsNotFoundProblemCarryingTheCorrelationId() {
        HttpResponse<String> response =
                Http.send(Http.bearer(Http.get(port, "/v1/does-not-exist"), token()).header("X-Request-Id", "trace-404"));

        assertProblem(response, 404, "NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isEqualTo("trace-404");
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("trace-404");
    }

    @Test
    void beanValidationFailureListsEachInvalidField() {
        HttpResponse<String> response =
                Http.send(Http.authedPostJson(port, token(), "/test-probe/echo", "{\"name\":\"\",\"amount\":-5}"));

        assertProblem(response, 400, "VALIDATION_FAILED");
        List<String> fields = JsonPath.read(response.body(), "$.errors[*].field");
        assertThat(fields).containsExactlyInAnyOrder("name", "amount");
    }

    @Test
    void validBodyPassesThrough() {
        HttpResponse<String> response =
                Http.send(Http.authedPostJson(port, token(), "/test-probe/echo", "{\"name\":\"a\",\"amount\":5}"));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void malformedJsonIsMalformedRequest() {
        HttpResponse<String> response = Http.send(Http.authedPostJson(port, token(), "/test-probe/echo", "{not json"));

        assertProblem(response, 400, "MALFORMED_REQUEST");
    }

    @Test
    void wrongMethodIsMethodNotAllowed() {
        HttpRequest.Builder delete = Http.bearer(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/test-probe/ok")).DELETE(), token());

        assertProblem(Http.send(delete), 405, "METHOD_NOT_ALLOWED");
    }

    @Test
    void unexpectedExceptionIsInternalErrorWithoutLeakingItsMessage() {
        HttpResponse<String> response = Http.send(Http.bearer(Http.get(port, "/test-probe/boom"), token()).header("X-Request-Id", "trace-500"));

        assertProblem(response, 500, "INTERNAL_ERROR");
        assertThat(response.body())
                .doesNotContain("internal-secret-detail")
                .doesNotContain("10.0.0.5")
                .doesNotContain("IllegalStateException");
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isEqualTo("An unexpected error occurred.");
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isEqualTo("trace-500");
    }

    @Test
    void missingTokenIsUnauthorizedProblem() {
        // P4 R-1 / AC-4: every route except the public auth ones needs a bearer token.
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/ok").header("X-Request-Id", "trace-401"));

        assertProblem(response, 401, "UNAUTHORIZED");
        assertThat(JsonPath.<String>read(response.body(), "$.correlationId")).isEqualTo("trace-401");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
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
