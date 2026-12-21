package com.flashforge.shared.correlation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.util.WebUtils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();
    private final Logger filterLogger = (Logger) LoggerFactory.getLogger(CorrelationIdFilter.class);
    private final ListAppender<ILoggingEvent> logEvents = new ListAppender<>();
    private final List<String> idsSeenByTheChain = new ArrayList<>();
    private final FilterChain recordingChain =
            (request, response) -> idsSeenByTheChain.add(MDC.get(CorrelationId.MDC_KEY));

    @BeforeEach
    void captureLogs() {
        logEvents.start();
        filterLogger.addAppender(logEvents);
    }

    @AfterEach
    void stopCapturing() {
        filterLogger.detachAppender(logEvents);
        MDC.clear();
    }

    @Test
    void exposesTheSameIdInTheMdcAndTheResponseAndClearsItAfterwards() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/anything");
        request.addHeader(CorrelationId.HEADER, "client-id-1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, recordingChain);

        assertThat(idsSeenByTheChain).containsExactly("client-id-1");
        assertThat(response.getHeader(CorrelationId.HEADER)).isEqualTo("client-id-1");
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
    }

    @Test
    void doesNotCarryAnIdOverToTheNextRequestOnTheSameThread() throws Exception {
        MockHttpServletRequest first = new MockHttpServletRequest("GET", "/anything");
        first.addHeader(CorrelationId.HEADER, "client-id-1");
        MockHttpServletResponse secondResponse = new MockHttpServletResponse();

        filter.doFilter(first, new MockHttpServletResponse(), recordingChain);
        filter.doFilter(new MockHttpServletRequest("GET", "/anything"), secondResponse, recordingChain);

        String secondId = secondResponse.getHeader(CorrelationId.HEADER);
        assertThat(secondId).isNotNull().isNotEqualTo("client-id-1");
        assertThat(idsSeenByTheChain).containsExactly("client-id-1", secondId);
    }

    @Test
    void logsAnUnhandledExceptionWithTheIdThenClearsItAndRethrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/broken");
        request.setQueryString("token=do-not-log");
        request.addHeader(CorrelationId.HEADER, "failing-request");
        MockHttpServletResponse response = new MockHttpServletResponse();
        IllegalStateException failure = new IllegalStateException("boom");
        FilterChain failingChain = (req, res) -> {
            throw failure;
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain)).isSameAs(failure);

        assertThat(response.getHeader(CorrelationId.HEADER)).isEqualTo("failing-request");
        assertThat(logEvents.list).singleElement().satisfies(event -> {
            assertThat(event.getMDCPropertyMap()).containsEntry(CorrelationId.MDC_KEY, "failing-request");
            assertThat(event.getFormattedMessage()).isEqualTo("Unhandled exception: GET /broken");
        });
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
    }

    /** The container dispatches to the error page after the first pass, on the same request. */
    @Test
    void reusesTheGeneratedIdForTheErrorDispatch() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/broken");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        String generatedId = response.getHeader(CorrelationId.HEADER);

        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(WebUtils.ERROR_REQUEST_URI_ATTRIBUTE, "/broken");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        MockHttpServletResponse errorResponse = new MockHttpServletResponse();
        filter.doFilter(request, errorResponse, recordingChain);

        assertThat(errorResponse.getHeader(CorrelationId.HEADER)).isEqualTo(generatedId);
        assertThat(idsSeenByTheChain).containsExactly(generatedId);
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
    }
}
