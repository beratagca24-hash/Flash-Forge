package com.flashforge.shared.error;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import com.flashforge.shared.correlation.CorrelationId;

/** Builds the RFC 9457 body shared by every error response. */
final class Problems {

    private Problems() {
    }

    static ProblemDetail describe(ProblemDetail problem, ErrorCode code) {
        problem.setType(code.type());
        problem.setTitle(code.title());
        problem.setProperty("code", code.name());
        problem.setProperty("correlationId", MDC.get(CorrelationId.MDC_KEY));
        return problem;
    }

    static ProblemDetail of(ErrorCode code, HttpStatusCode status, String detail) {
        return describe(ProblemDetail.forStatusAndDetail(status, detail), code);
    }

    /** The content type is fixed so that an unusual {@code Accept} header cannot suppress the body. */
    static ResponseEntity<Object> response(ProblemDetail problem) {
        return response(problem, HttpHeaders.EMPTY);
    }

    static ResponseEntity<Object> response(ProblemDetail problem, HttpHeaders headers) {
        return ResponseEntity.status(problem.getStatus())
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
