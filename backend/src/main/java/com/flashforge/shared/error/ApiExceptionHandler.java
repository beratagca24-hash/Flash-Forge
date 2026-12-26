package com.flashforge.shared.error;

import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.flashforge.shared.transaction.DatabaseFailures;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;

/** Turns every exception raised inside Spring MVC into the API error format. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** Seconds; ADR-011 §5. */
    private static final String RETRY_AFTER_SECONDS = "1";

    /** {@code flashforge_http_service_busy_total} (Architecture.md §13): every {@code 503 SERVICE_BUSY} answer. */
    static final String SERVICE_BUSY_METRIC = "flashforge.http.service.busy";

    private final Counter serviceBusy;

    ApiExceptionHandler(MeterRegistry meterRegistry) {
        this.serviceBusy = Counter.builder(SERVICE_BUSY_METRIC)
                .description("HTTP requests answered 503 SERVICE_BUSY (database pool, lock or statement timeout, lost connection)")
                .register(meterRegistry);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Object> handleBusiness(BusinessException exception, HttpServletRequest request) {
        ErrorCode code = exception.errorCode();
        return respond(Problems.of(code, HttpStatusCode.valueOf(code.status()), exception.getMessage()), request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthentication(AuthenticationException exception, HttpServletRequest request) {
        return respond(Problems.of(ErrorCode.AUTHENTICATION_REQUIRED, HttpStatus.UNAUTHORIZED,
                "Authentication is required."), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException exception, HttpServletRequest request) {
        boolean csrf = exception instanceof CsrfException;
        ErrorCode code = csrf ? ErrorCode.CSRF_TOKEN_INVALID : ErrorCode.ACCESS_DENIED;
        return respond(Problems.of(code, HttpStatus.FORBIDDEN,
                csrf ? "The CSRF token is missing or invalid." : "Access is denied."), request);
    }

    /**
     * A temporarily unavailable database (pool timeout, statement timeout, retries used up, lost connection) is
     * reported as {@code 503 SERVICE_BUSY}; any other database failure is unexpected.
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Object> handleDatabase(RuntimeException exception, HttpServletRequest request) {
        if (!DatabaseFailures.isServiceBusy(exception)) {
            return handleUnexpected(exception, request);
        }
        serviceBusy.increment();
        log.warn("Database busy (SQLSTATE {}): {} {}", DatabaseFailures.sqlState(exception), request.getMethod(),
                request.getRequestURI());
        ProblemDetail problem = Problems.of(ErrorCode.SERVICE_BUSY, HttpStatus.SERVICE_UNAVAILABLE,
                "The service is busy. Please retry later.");
        problem.setInstance(URI.create(request.getRequestURI()));
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        return Problems.response(problem, headers);
    }

    /** The cause goes to the log only; the client learns nothing beyond the correlation ID. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("Unhandled exception: {} {}", request.getMethod(), request.getRequestURI(), exception);
        return respond(Problems.of(ErrorCode.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred."), request);
    }

    /** Every exception that Spring MVC handles itself passes through here. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(exception, body, headers, status, request);
        if (response == null || !(response.getBody() instanceof ProblemDetail problem)) {
            return response;
        }
        Problems.describe(problem, ErrorCode.forStatus(status.value()));
        HttpServletRequest servletRequest = ((ServletWebRequest) request).getRequest();
        if (status.is5xxServerError()) {
            log.error("Unhandled exception: {} {}", servletRequest.getMethod(), servletRequest.getRequestURI(),
                    exception);
            problem.setDetail("An unexpected error occurred.");
        }
        HttpHeaders problemHeaders = new HttpHeaders();
        problemHeaders.putAll(response.getHeaders());
        problemHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return new ResponseEntity<>(problem, problemHeaders, response.getStatusCode());
    }

    private static ResponseEntity<Object> respond(ProblemDetail problem, HttpServletRequest request) {
        problem.setInstance(URI.create(request.getRequestURI()));
        return Problems.response(problem);
    }
}
