package com.isixs.paceon.api.common.tracing;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestTraceFilterTest {

    private final RequestTraceFilter filter = new RequestTraceFilter();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void storesRequestTraceIdInMdcAndResponseHeader() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestTraceFilter.TRACE_HEADER, "client-trace-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> traceIdInsideRequest = new AtomicReference<>();

        filter.doFilter(request, response, (servletRequest, servletResponse) ->
                traceIdInsideRequest.set(MDC.get(RequestTraceFilter.MDC_TRACE_ID))
        );

        assertThat(traceIdInsideRequest.get()).isEqualTo("client-trace-123");
        assertThat(response.getHeader(RequestTraceFilter.TRACE_HEADER))
                .isEqualTo("client-trace-123");
        assertThat(MDC.get(RequestTraceFilter.MDC_TRACE_ID)).isNull();
    }

    @Test
    void replacesUnsafeTraceId() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestTraceFilter.TRACE_HEADER, "invalid trace\nvalue");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
        });

        assertThat(response.getHeader(RequestTraceFilter.TRACE_HEADER))
                .matches("[0-9a-f-]{36}");
    }
}
