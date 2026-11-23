package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

/** AC-5 and EC-3 over real HTTP. */
@ApiIntegrationTest
class CorrelationIdIT {

    static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @LocalServerPort
    int port;

    @Test
    void wellFormedRequestIdIsEchoed() {
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/ok").header("X-Request-Id", "abc-123"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("abc-123");
    }

    @Test
    void missingRequestIdGetsAGeneratedUuid() {
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/ok"));

        assertThat(response.headers().firstValue("X-Request-Id")).hasValueSatisfying(id -> assertThat(id).matches(UUID_PATTERN));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "has space",
        "<script>alert(1)</script>",
        "x0123456789012345678901234567890123456789012345678901234567890123" // 65 chars
    })
    void unacceptableRequestIdIsReplaced(String supplied) {
        HttpResponse<String> response = Http.send(Http.get(port, "/test-probe/ok").header("X-Request-Id", supplied));

        String returned = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(returned).matches(UUID_PATTERN).isNotEqualTo(supplied);
        assertThat(response.body()).doesNotContain(supplied);
    }
}
