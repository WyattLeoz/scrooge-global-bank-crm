package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps the local-only control-flow exceptions to RFC 9457 problems, distinct from generic 500s.
 * Ordered ahead of the global handler so its specific mappings win over the catch-all.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@Profile("local-console")
public class LocalConsoleExceptionHandler {

    @ExceptionHandler(LocalDatabaseOperationRefusedException.class)
    ProblemDetail refused(LocalDatabaseOperationRefusedException exception, HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "local-operation-refused", exception.getMessage(), request);
    }

    @ExceptionHandler(LocalOperationInProgressException.class)
    ProblemDetail inProgress(LocalOperationInProgressException exception, HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "local-operation-in-progress", exception.getMessage(), request);
    }

    @ExceptionHandler(UnknownLocalIdentityException.class)
    ProblemDetail unknownPreset(UnknownLocalIdentityException exception, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "unknown-local-identity", exception.getMessage(), request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail == null ? status.getReasonPhrase() : detail);
        problem.setTitle(status.getReasonPhrase());
        problem.setType(URI.create("https://api.scrooge.example/problems/" + code));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", CorrelationIdFilter.correlationId(request));
        return problem;
    }
}
