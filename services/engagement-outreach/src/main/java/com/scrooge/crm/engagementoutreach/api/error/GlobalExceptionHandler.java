package com.scrooge.crm.engagementoutreach.api.error;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.admin.AdminValidationException;
import com.scrooge.crm.engagementoutreach.domain.admin.AlreadyClosedException;
import com.scrooge.crm.engagementoutreach.domain.admin.ClosureNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.admin.IllegalCampaignTransitionException;
import com.scrooge.crm.engagementoutreach.domain.admin.StaleVersionException;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptValidationException;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactHardBlockException;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactRuleViolationException;
import com.scrooge.crm.engagementoutreach.domain.attempt.IdempotencyKeyReusedException;
import com.scrooge.crm.engagementoutreach.domain.attempt.RateLimitExceededException;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import java.time.Instant;
import com.scrooge.crm.engagementoutreach.domain.access.ForbiddenOperationException;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into RFC 9457 problem+json with a stable {@code type} URI, a {@code code}
 * and the request's correlation id. Exception messages and stack traces never reach the caller.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    public static final String TYPE_ROOT = "https://api.scrooge.example/problems/";

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ForbiddenOperationException.class)
    ProblemDetail forbidden(ForbiddenOperationException exception) {
        return problem(HttpStatus.FORBIDDEN, "operation-forbidden", "The operation is not permitted");
    }

    /** Missing and not-yours look the same, so client ids can't be probed. */
    @ExceptionHandler(ClientNotFoundException.class)
    ProblemDetail clientNotFound(ClientNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "client-not-found", "No such client");
    }

    /** Criteria or product fit that is not valid: 400 with an RFC 6901 pointer into the request body. */
    @ExceptionHandler(CriteriaException.class)
    ProblemDetail invalidCriteria(CriteriaException exception) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "invalid-criteria", exception.getMessage());
        problem.setProperty("pointer", exception.pointer());
        return problem;
    }

    @ExceptionHandler(AdminValidationException.class)
    ProblemDetail invalidAdminRequest(AdminValidationException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "validation-failed", "The request is invalid");
        problem.setProperty("fields", exception.violations().stream()
                .map(v -> new FieldProblem(v.field(), v.message())).toList());
        return problem;
    }

    /** Someone else saved the campaign first: reload, then edit again. */
    @ExceptionHandler({StaleVersionException.class, ObjectOptimisticLockingFailureException.class})
    ProblemDetail staleVersion(RuntimeException exception) {
        return problem(HttpStatus.CONFLICT, "stale-version", "The campaign changed since it was loaded");
    }

    @ExceptionHandler(IllegalCampaignTransitionException.class)
    ProblemDetail illegalTransition(IllegalCampaignTransitionException exception) {
        return problem(HttpStatus.CONFLICT, "illegal-transition", exception.getMessage());
    }

    @ExceptionHandler(AlreadyClosedException.class)
    ProblemDetail alreadyClosed(AlreadyClosedException exception) {
        return problem(HttpStatus.CONFLICT, "already-closed", "The client is already closed to outreach");
    }

    @ExceptionHandler(ClosureNotFoundException.class)
    ProblemDetail closureNotFound(ClosureNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "closure-not-found", "No such closure for this client");
    }

    /** Client Management could not decide a write: fail closed, nothing written (spec §23.2). */
    @ExceptionHandler(ClientAccessUnavailableException.class)
    ResponseEntity<ProblemDetail> clientAccessUnavailable(ClientAccessUnavailableException exception) {
        LOG.warn("Client access decision unavailable; refusing the write", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "5")
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "dependency-unavailable",
                        "A required service is temporarily unavailable; try again shortly"));
    }

    @ExceptionHandler(com.scrooge.crm.engagementoutreach.domain.scope.PublishedDataUnavailableException.class)
    ResponseEntity<ProblemDetail> staleClientFacts(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5")
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "client-facts-unavailable", "Fresh client facts are temporarily unavailable; try again shortly"));
    }

    @ExceptionHandler(CampaignNotFoundException.class)
    ProblemDetail campaignNotFound(CampaignNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "campaign-not-found", "No such campaign");
    }

    @ExceptionHandler(CallbackNotFoundException.class)
    ProblemDetail callbackNotFound(CallbackNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "callback-not-found", "No such callback");
    }

    /** The request is well-formed but its values are not acceptable (spec §9 validation). */
    @ExceptionHandler(AttemptValidationException.class)
    ProblemDetail invalidAttempt(AttemptValidationException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "validation-failed", "The attempt is invalid");
        problem.setProperty("fields", exception.violations().stream()
                .map(v -> new FieldProblem(v.field(), v.message())).toList());
        return problem;
    }

    /** Contacting a closed or inactive client outbound: never allowed, cannot be acknowledged (ADR 0005). */
    @ExceptionHandler(ContactHardBlockException.class)
    ProblemDetail hardBlock(ContactHardBlockException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "contact-hard-block",
                "This contact cannot be recorded as outbound");
        problem.setProperty("violations", violations(exception.violations()));
        return problem;
    }

    /** Soft rules: resend with {@code acknowledgedViolations} listing every code to record it anyway. */
    @ExceptionHandler(ContactRuleViolationException.class)
    ProblemDetail ruleViolation(ContactRuleViolationException exception) {
        ProblemDetail problem = problem(HttpStatus.CONFLICT, "contact-rule-violation",
                "This contact breaks outreach rules");
        problem.setTitle("This contact breaks outreach rules");
        problem.setProperty("violations", violations(exception.violations()));
        return problem;
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ProblemDetail idempotencyKeyReused(IdempotencyKeyReusedException exception) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency-key-reused",
                "This Idempotency-Key was already used for another client");
    }

    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<ProblemDetail> rateLimited(RateLimitExceededException exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .body(problem(HttpStatus.TOO_MANY_REQUESTS, "rate-limited", "Too many attempts logged; wait a minute"));
    }

    /** Bean validation outside Spring MVC's own parameter validation. Names the parameters, not the values. */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail constraintViolation(ConstraintViolationException exception) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "validation-failed", "The request is invalid");
        problem.setProperty("fields", exception.getConstraintViolations().stream()
                .map(v -> new FieldProblem(lastNode(v.getPropertyPath().toString()), v.getMessage()))
                .toList());
        return problem;
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception) {
        LOG.error("Unhandled exception", exception);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "An unexpected error occurred");
    }

    /** Lists the invalid fields by name, without echoing the rejected values. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "validation-failed", "The request is invalid");
        List<FieldProblem> fields = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldProblem(error.getField(), error.getDefaultMessage()))
                .toList();
        problem.setProperty("fields", fields);
        return ResponseEntity.badRequest().body(problem);
    }

    /** Spring's own errors (404, 405, unreadable body...) get the same envelope and a generic detail. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        HttpStatus status = HttpStatus.valueOf(statusCode.value());
        ProblemDetail problem = problem(status, codeFor(status), status.getReasonPhrase());
        return ResponseEntity.status(status).headers(headers).body(problem);
    }

    private static List<ViolationProblem> violations(List<RuleViolation> violations) {
        return violations.stream().map(v -> new ViolationProblem(v.code().name(), v.message(), v.availableFrom()))
                .toList();
    }

    private static String lastNode(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    private static String codeFor(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "bad-request";
            case NOT_FOUND -> "not-found";
            case METHOD_NOT_ALLOWED -> "method-not-allowed";
            case NOT_ACCEPTABLE -> "not-acceptable";
            case UNSUPPORTED_MEDIA_TYPE -> "unsupported-media-type";
            case UNPROCESSABLE_CONTENT -> "validation-failed";
            default -> status.is5xxServerError() ? "internal-error" : "request-rejected";
        };
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_ROOT + code));
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("code", code);
        String correlationId = MDC.get("correlationId");
        problem.setProperty("correlationId", correlationId == null ? "unavailable" : correlationId);
        return problem;
    }

    record FieldProblem(String field, String message) {
    }

    record ViolationProblem(String code, String message, Instant availableFrom) {
    }
}
