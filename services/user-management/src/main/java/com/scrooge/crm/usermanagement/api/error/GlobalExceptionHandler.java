package com.scrooge.crm.usermanagement.api.error;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import java.net.URI;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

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

    private static final String PROBLEM_TYPE_PREFIX = "urn:crm:problem:";
    private static final URI VALIDATION = URI.create("urn:crm:problem:validation-failed");
    private static final URI CONFLICT = URI.create("urn:crm:problem:conflicting-state");
    private static final URI INTERNAL = URI.create("urn:crm:problem:internal-error");
    private static final URI SESSION_INVALID = URI.create("urn:crm:problem:session-invalid");
    private static final String INVALID_BODY_DETAIL = "request body is invalid";

    /**
     * Request body failed validation. Reports which fields, since the caller
     * supplied them and already knows their values.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String fields = describeFields(ex.getBindingResult().getFieldErrors()).orElse(INVALID_BODY_DETAIL);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, fields);
        problem.setType(VALIDATION);
        problem.setTitle("Validation failed");
        problem.setProperty("code", "validation-error");
        return problem;
    }

    /**
     * A constraint on a handler parameter failed - a header, a query value, or a body validated
     * alongside them. A body reports its fields and rules; a parameter constraint names the parameter
     * only, never its value.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleParameterValidation(HandlerMethodValidationException ex) {
        List<FieldError> fieldErrors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream())
                .filter(FieldError.class::isInstance)
                .map(FieldError.class::cast)
                .toList();
        String fields = describeFields(fieldErrors).orElseGet(() -> "invalid: " + parameterNames(ex));

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, fields);
        problem.setType(VALIDATION);
        problem.setTitle("Validation failed");
        problem.setProperty("code", "validation-error");
        return problem;
    }

    /** Field-level validation detail, sorted and de-duplicated, e.g. {@code firstName: must not be blank}. */
    private static Optional<String> describeFields(List<FieldError> fieldErrors) {
        return fieldErrors.stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .distinct()
                .sorted()
                .reduce((a, b) -> a + "; " + b);
    }

    /** The constrained parameter names, for a request that carries no field-level detail. */
    private static String parameterNames(HandlerMethodValidationException ex) {
        return ex.getParameterValidationResults().stream()
                .map(result -> result.getMethodParameter().getParameterName())
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .reduce((a, b) -> a + ", " + b)
                .orElse("request");
    }

    /**
     * A request Spring MVC could not bind: an unreadable or unknown-property body, a missing
     * required header, a path or query value of the wrong type. Generic detail, because these
     * exceptions' messages quote the offending input.
     */
    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class})
    public ProblemDetail handleMalformedRequest(Exception ex) {
        log.info("rejected malformed request: {}", ex.getClass().getSimpleName());

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request could not be read.");
        problem.setType(VALIDATION);
        problem.setTitle("Invalid request");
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
     * Every refusal the domain names. The problem carries its own type, title, code and detail; this
     * maps its kind to a status. A reauthentication refusal is 401 with a Bearer challenge, so the
     * frontend signs the user in again.
     *
     * <p>The log gets the exception message - a problem name and at most a server-minted identifier
     * or a fixed classification - and a cause's class only: a provider's message can contain
     * resource identifiers.
     */
    @ExceptionHandler(ProblemException.class)
    public ResponseEntity<ProblemDetail> handleProblem(ProblemException ex) {
        Problem problem = ex.problem();
        if (problem.kind() == Problem.Kind.UNAVAILABLE) {
            log.warn("dependency unavailable: {}{}", ex.getMessage(),
                    ex.getCause() == null ? "" : " cause=" + ex.getCause().getClass().getSimpleName());
        } else {
            log.info("request refused: {}", ex.getMessage());
        }
        HttpStatus status = switch (problem.kind()) {
            case INVALID -> HttpStatus.BAD_REQUEST;
            case REAUTHENTICATION_REQUIRED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(problem(status, problem));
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

    /** PostgreSQL's SQLState for a unique-constraint violation. */
    private static final String UNIQUE_VIOLATION = "23505";

    /**
     * A unique constraint refused a concurrent write - above all the loser of two simultaneous creations
     * for one email, which passes the reservation pre-check and then loses on
     * {@code uq_crm_user_email_normalized}. 409, like any other state conflict.
     *
     * <p>Only a unique violation. A NOT NULL, foreign-key or check violation means a defect rather than a
     * client conflict, so it goes to the internal-error path and its alerting. Class name and SQLState only
     * in the log: PostgreSQL's detail quotes the conflicting key, and that key can be an email.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleIntegrityViolation(DataIntegrityViolationException ex) {
        String sqlState = ex.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
        if (!UNIQUE_VIOLATION.equals(sqlState)) {
            return handleUnexpected(ex);
        }
        log.warn("rejected by unique constraint: {} sqlState={}", ex.getClass().getSimpleName(), sqlState);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "The requested operation is not permitted in the current state.");
        problem.setType(CONFLICT);
        problem.setTitle("Conflicting state");
        return problem;
    }

    /**
     * The actor lost authorised access while the request was in flight, found by the final
     * pre-commit recheck. A session refusal is 401, so the frontend signs the user in again; an
     * account refusal is 403. The specific reason stays in the log.
     */
    @ExceptionHandler(ActorAuthorizationException.class)
    public ResponseEntity<ProblemDetail> handleActorAuthorization(ActorAuthorizationException ex) {
        log.info("actor refused at final authorisation recheck: {}", ex.reason());
        if (ex.reason().concernsSession()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .body(problem(HttpStatus.UNAUTHORIZED, SESSION_INVALID, "Session invalid", "SESSION_INVALID",
                            "A valid CRM session is required."));
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem(HttpStatus.FORBIDDEN, Problem.FORBIDDEN));
    }

    private static ProblemDetail problem(HttpStatus status, Problem problem) {
        return problem(status, URI.create(PROBLEM_TYPE_PREFIX + problem.type()), problem.title(), problem.code(),
                problem.detail());
    }

    private static ProblemDetail problem(HttpStatus status, URI type, String title, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(type);
        problem.setTitle(title);
        problem.setProperty("code", code);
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
