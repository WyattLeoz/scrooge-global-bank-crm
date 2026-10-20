package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private CorrelationIdFilter filter;

    @BeforeEach
    void setUp() {
        filter = new CorrelationIdFilter();
        MDC.clear();
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void suppliedValidCorrelationIdIsPreservedAndPropagatedToMdcAndHeader() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "client-req-9988-abc");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> mdcValueDuringFilter = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            mdcValueDuringFilter.set(MDC.get(CorrelationIdFilter.MDC_KEY));
        };

        filter.doFilter(request, response, chain);

        assertThat(mdcValueDuringFilter.get()).isEqualTo("client-req-9988-abc");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("client-req-9988-abc");
        assertThat(request.getAttribute(CorrelationIdFilter.ATTRIBUTE)).isEqualTo("client-req-9988-abc");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void missingCorrelationIdGeneratesSafeUuidAndCleansUpMdc() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> mdcValueDuringFilter = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            mdcValueDuringFilter.set(MDC.get(CorrelationIdFilter.MDC_KEY));
        };

        filter.doFilter(request, response, chain);

        String generated = mdcValueDuringFilter.get();
        assertThat(generated).isNotBlank();
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(generated);
        assertThat(request.getAttribute(CorrelationIdFilter.ATTRIBUTE)).isEqualTo(generated);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void unsafeCorrelationIdIsReplacedWithSafeUuid() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "bad/val;drop table;");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> mdcValueDuringFilter = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            mdcValueDuringFilter.set(MDC.get(CorrelationIdFilter.MDC_KEY));
        };

        filter.doFilter(request, response, chain);

        String generated = mdcValueDuringFilter.get();
        assertThat(generated).isNotEqualTo("bad/val;drop table;");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(generated);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void correlationIdReturnsTheInstalledRequestAttribute() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CorrelationIdFilter.ATTRIBUTE, "installed-correlation-id");

        assertThat(CorrelationIdFilter.correlationId(request)).isEqualTo("installed-correlation-id");
    }

    @Test
    void correlationIdReturnsUnavailableWhenTheAttributeIsMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        assertThat(CorrelationIdFilter.correlationId(request)).isEqualTo("unavailable");
    }

    @Test
    void mdcIsClearedEvenIfFilterChainThrowsException() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "req-with-exception");
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo("req-with-exception");
            throw new RuntimeException("Simulated downstream failure");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
            .isInstanceOf(RuntimeException.class)
            .hasMessage("Simulated downstream failure");

        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}
