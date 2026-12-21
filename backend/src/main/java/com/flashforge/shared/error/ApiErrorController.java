package com.flashforge.shared.error;

import java.net.URI;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The container's error page, for failures that never reach {@link ApiExceptionHandler}, such as an
 * exception in a servlet filter. Replaces Spring Boot's default error body.
 */
@RestController
class ApiErrorController implements ErrorController {

    @RequestMapping("${server.error.path:${error.path:/error}}")
    ResponseEntity<Object> error(HttpServletRequest request) {
        // Without an error status somebody requested the error page itself.
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer value ? value : 404;
        ErrorCode code = ErrorCode.forStatus(status);
        ProblemDetail problem = Problems.of(code, HttpStatusCode.valueOf(status), code.title() + ".");
        Object path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        problem.setInstance(URI.create(path != null ? path.toString() : request.getRequestURI()));
        return Problems.response(problem);
    }
}
