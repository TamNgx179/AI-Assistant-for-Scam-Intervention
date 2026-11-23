package com.scamintervention.platform.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** EC-3 at unit level, including values an HTTP client refuses to send (CR/LF). */
class CorrelationIdFilterTest {

    static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @ParameterizedTest
    @ValueSource(strings = {"abc-123", "A.b_c-9", "x123456789012345678901234567890123456789012345678901234567890123"})
    void acceptsWellFormedIdsUpTo64Characters(String id) {
        assertThat(CorrelationIdFilter.resolve(id)).isEqualTo(id);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "line\r\nX-Injected: 1",
        "has space",
        "<b>",
        "ä-unicode",
        "x0123456789012345678901234567890123456789012345678901234567890123"
    })
    void replacesAnythingElseWithAUuid(String id) {
        assertThat(CorrelationIdFilter.resolve(id)).matches(UUID_PATTERN).isNotEqualTo(id);
    }

    @Test
    void exposesTheIdInMdcDuringTheRequestAndClearsItAfterwards() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "trace-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        new CorrelationIdFilter().doFilter(request, response,
                (req, res) -> seenInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

        assertThat(seenInChain.get()).isEqualTo("trace-1");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("trace-1");
        assertThat(request.getAttribute(CorrelationIdFilter.ATTRIBUTE)).isEqualTo("trace-1");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void clearsMdcEvenWhenTheChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");

        assertThatThrownBy(() -> new CorrelationIdFilter().doFilter(request, new MockHttpServletResponse(),
                (req, res) -> {
                    throw new IllegalStateException("boom");
                }))
                .hasMessage("boom");

        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}
