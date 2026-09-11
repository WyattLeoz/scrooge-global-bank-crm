package com.scrooge.crm.usermanagement.api.error;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns exceptions into RFC 9457 problem responses.
 *
 * <p>Central by design: controllers throw, and never assemble an error body, so
 * the disclosure rules below hold everywhere rather than per endpoint.
 *
 * <p>Responses must not enable account enumeration. No handler here reveals
 * whether a user, email or session exists, nor echoes a submitted address back.
 * Detail is written for an operator reading logs by correlation ID, not for the
 * caller.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final URI VALIDATION = URI.create("urn:crm:problem:validation-failed");
    private static final URI CONFLICT = URI.create("urn:crm:problem:conflicting-state");
    private static final URI INTERNAL = URI.create("urn:crm:problem:internal-error");

    /**
     * Request body failed validation. Reports which fields, since the caller
     * supplied them and already knows their values.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .sorted()
                .reduce((a, b) -> a + "; " + b)
                .orElse("request body is invalid");

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, fields);
        problem.setType(VALIDATION);
        problem.setTitle("Validation failed");
        return problem;
    }

    /**
     * A domain invariant refused the operation — re-enabling a deleted account,
     * activating an account that is not pending, and similar.
     *
     * <p>409 rather than 400: the request was well-formed, the current state
     * disallowed it. The message is deliberately generic, because the specific
     * reason would disclose the target account's state to a caller who may not
     * be entitled to read it.
     */
    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleConflict(IllegalStateException ex) {
        log.warn("rejected by domain invariant", ex);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "The requested operation is not permitted in the current state.");
        problem.setType(CONFLICT);
        problem.setTitle("Conflicting state");
        return problem;
    }

    /**
     * Bad argument reaching the domain — an unassignable role, a malformed
     * identifier. Generic detail, same disclosure reasoning as above.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleBadArgument(IllegalArgumentException ex) {
        log.warn("rejected invalid argument", ex);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "The request could not be processed.");
        problem.setType(VALIDATION);
        problem.setTitle("Invalid request");
        return problem;
    }

    /**
     * Anything unhandled. The exception goes to the log; the caller gets nothing
     * but a correlation-friendly message, so a stack trace or SQL fragment can
     * never reach an external client.
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("unhandled exception", ex);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
        problem.setType(INTERNAL);
        problem.setTitle("Internal error");
        return problem;
    }
}
