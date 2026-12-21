package com.flashforge.shared.correlation;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Gives every HTTP request a {@link CorrelationId}: returned in the response header and held in the MDC
 * while the request is processed. Runs first, so that later filters log with the ID as well.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorrelationIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CorrelationIdFilter.class);

    /** Keeps the ID on the request, so that its error dispatch uses the same one. */
    private static final String REQUEST_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".correlationId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String correlationId = (String) request.getAttribute(REQUEST_ATTRIBUTE);
        if (correlationId == null) {
            correlationId = CorrelationId.resolve(request.getHeader(CorrelationId.HEADER));
            request.setAttribute(REQUEST_ATTRIBUTE, correlationId);
        }
        response.setHeader(CorrelationId.HEADER, correlationId);
        MDC.put(CorrelationId.MDC_KEY, correlationId);
        try {
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException exception) {
            // The container logs this only after the MDC is cleared, so without this line the failure
            // could not be traced to its request. No query string or headers: they may carry secrets.
            log.error("Unhandled exception: {} {}", request.getMethod(), request.getRequestURI(), exception);
            throw exception;
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
