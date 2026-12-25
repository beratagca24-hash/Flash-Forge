package com.flashforge.shared.error;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.flashforge.shared.correlation.CorrelationId;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Answers a database failure raised in a servlet filter, before Spring MVC, in the API error format: the same
 * {@link ApiExceptionHandler} decides, so an unreachable database is {@code 503 SERVICE_BUSY} with
 * {@code Retry-After} (ADR-011 §5) and anything else {@code 500 INTERNAL_ERROR}.
 *
 * <p>The case is the session lookup (Spring Session JDBC, ADR-012), which runs in the filter chain for every request
 * with a session cookie. Without this filter its failure goes to the container's error page, whose dispatch looks up
 * the session again, fails again and leaves the client with the container's HTML 500 page (found by the
 * database-outage chaos test, TEST-009). Runs right after {@code CorrelationIdFilter}, before the session filter.
 * A response that is already committed is left alone.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class FilterDatabaseFailureFilter extends OncePerRequestFilter {

    private final HandlerExceptionResolver exceptionResolver;

    FilterDatabaseFailureFilter(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException failure) {
            RuntimeException databaseFailure = databaseFailure(failure);
            if (databaseFailure == null || response.isCommitted()) {
                throw failure;
            }
            String correlationId = response.getHeader(CorrelationId.HEADER);
            response.reset();
            if (correlationId != null) {
                response.setHeader(CorrelationId.HEADER, correlationId);
            }
            if (exceptionResolver.resolveException(request, response, null, databaseFailure) == null) {
                throw failure;
            }
        }
    }

    /** The first {@link DataAccessException} or {@link TransactionException} in the cause chain, or {@code null}. */
    private static RuntimeException databaseFailure(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof DataAccessException || current instanceof TransactionException) {
                return (RuntimeException) current;
            }
        }
        return null;
    }
}
