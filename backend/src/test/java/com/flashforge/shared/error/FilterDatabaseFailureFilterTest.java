package com.flashforge.shared.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLTransientConnectionException;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import com.flashforge.shared.correlation.CorrelationId;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

/**
 * The filter that answers database failures of the filter chain (the session lookup during a database outage,
 * TEST-009) through the API exception handler instead of the container's error page. The end-to-end case is
 * {@code DatabaseOutageIT}.
 */
class FilterDatabaseFailureFilterTest {

    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final FilterDatabaseFailureFilter filter = new FilterDatabaseFailureFilter(resolver);
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/reservations");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void aDatabaseFailureOfTheChainIsHandedToTheExceptionHandlerAndKeepsTheCorrelationId() throws Exception {
        CannotCreateTransactionException failure = new CannotCreateTransactionException("no connection",
                new SQLTransientConnectionException("Connection is not available"));
        response.setHeader(CorrelationId.HEADER, "corr-1");
        response.setHeader("X-Other", "dropped");
        when(resolver.resolveException(same(request), same(response), isNull(), same(failure)))
                .thenReturn(new ModelAndView());

        filter.doFilter(request, response, failingWith(failure));

        verify(resolver).resolveException(same(request), same(response), isNull(), same(failure));
        assertThat(response.getHeader(CorrelationId.HEADER)).isEqualTo("corr-1");
        assertThat(response.getHeader("X-Other")).isNull();
    }

    @Test
    void aDatabaseFailureWrappedInAServletExceptionIsFoundInTheCauseChain() throws Exception {
        CannotGetJdbcConnectionException failure = new CannotGetJdbcConnectionException("no connection");
        when(resolver.resolveException(any(), any(), isNull(), same(failure))).thenReturn(new ModelAndView());

        filter.doFilter(request, response, failingWith(new ServletException("wrapped", failure)));

        verify(resolver).resolveException(same(request), same(response), isNull(), same(failure));
    }

    @Test
    void anyOtherFailureIsRethrownUntouched() {
        IllegalStateException failure = new IllegalStateException("not a database failure");

        assertThatThrownBy(() -> filter.doFilter(request, response, failingWith(failure))).isSameAs(failure);
        verify(resolver, never()).resolveException(any(), any(), any(), any());
    }

    @Test
    void aFailureAfterTheResponseWasCommittedIsRethrown() {
        CannotGetJdbcConnectionException failure = new CannotGetJdbcConnectionException("no connection");
        response.setCommitted(true);

        assertThatThrownBy(() -> filter.doFilter(request, response, failingWith(failure))).isSameAs(failure);
        verify(resolver, never()).resolveException(any(), any(), any(), any());
    }

    @Test
    void aFailureNoHandlerResolvesIsRethrown() {
        CannotGetJdbcConnectionException failure = new CannotGetJdbcConnectionException("no connection");

        assertThatThrownBy(() -> filter.doFilter(request, response, failingWith(failure))).isSameAs(failure);
    }

    private static FilterChain failingWith(Exception failure) {
        return (request, response) -> {
            if (failure instanceof ServletException servlet) {
                throw servlet;
            }
            throw (RuntimeException) failure;
        };
    }
}
