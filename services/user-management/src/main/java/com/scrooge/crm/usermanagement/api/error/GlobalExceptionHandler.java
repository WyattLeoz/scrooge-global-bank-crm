package com.scrooge.crm.usermanagement.api.error;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionUnavailableException;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadUnavailableException;
import com.scrooge.crm.usermanagement.domain.audit.AuditCallerForbiddenException;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeVerificationException;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingIncompleteException;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.ReauthenticationRequiredException;
import com.scrooge.crm.usermanagement.domain.VerificationServiceUnavailableException;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionConflictException;
import com.scrooge.crm.usermanagement.domain.promotion.IneligibleTransferTargetException;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException;
import com.scrooge.crm.usermanagement.domain.credential.PasswordPolicyException;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryIncompleteException;
import com.scrooge.crm.usermanagement.domain.credential.ResetCodeInvalidException;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;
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

    private static final URI VALIDATION = URI.create("urn:crm:problem:validation-failed");
    private static final URI CONFLICT = URI.create("urn:crm:problem:conflicting-state");
    private static final URI INTERNAL = URI.create("urn:crm:problem:internal-error");
    private static final URI FORBIDDEN = URI.create("urn:crm:problem:forbidden");
    private static final URI USER_NOT_FOUND = URI.create("urn:crm:problem:user-not-found");
    private static final URI AUDIT_EVENT_NOT_FOUND = URI.create("urn:crm:problem:audit-event-not-found");
    private static final URI USER_DELETED = URI.create("urn:crm:problem:user-deleted");
    private static final URI SESSION_INVALID = URI.create("urn:crm:problem:session-invalid");
    private static final URI EMAIL_UNAVAILABLE = URI.create("urn:crm:problem:email-unavailable");
    private static final URI USER_NOT_PENDING = URI.create("urn:crm:problem:user-not-pending");
    private static final URI USER_STATUS_CONFLICT = URI.create("urn:crm:problem:user-status-conflict");
    private static final URI ONBOARDING_INCOMPLETE = URI.create("urn:crm:problem:onboarding-incomplete");
    private static final URI PROVIDER_UNAVAILABLE = URI.create("urn:crm:problem:identity-provider-unavailable");
    private static final URI AUDIT_CONFLICT = URI.create("urn:crm:problem:audit-event-conflict");
    private static final URI AUDIT_UNAVAILABLE = URI.create("urn:crm:problem:audit-store-unavailable");
    private static final String NOT_PERMITTED_DETAIL = "The caller is not permitted to perform this operation.";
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

    @ExceptionHandler(AuditIngestionConflictException.class)
    public ProblemDetail handleAuditConflict(AuditIngestionConflictException ex) {
        log.warn("conflicting shared audit event refused");
        return problem(HttpStatus.CONFLICT, AUDIT_CONFLICT, "Audit event conflict", "AUDIT_EVENT_CONFLICT",
                "A different audit event already uses this event identifier.");
    }

    @ExceptionHandler(AuditIngestionUnavailableException.class)
    public ProblemDetail handleAuditUnavailable(AuditIngestionUnavailableException ex) {
        log.warn("shared audit store unavailable");
        return problem(HttpStatus.SERVICE_UNAVAILABLE, AUDIT_UNAVAILABLE, "Audit store unavailable",
                "AUDIT_STORE_UNAVAILABLE", "The audit event could not be durably accepted.");
    }

    @ExceptionHandler(AuditReadUnavailableException.class)
    public ProblemDetail handleAuditReadUnavailable(AuditReadUnavailableException ex) {
        log.warn("shared audit read unavailable");
        return problem(HttpStatus.SERVICE_UNAVAILABLE, AUDIT_UNAVAILABLE, "Audit store unavailable",
                "AUDIT_STORE_UNAVAILABLE", "Audit history is temporarily unavailable. Please try again.");
    }

    @ExceptionHandler(AuditCallerForbiddenException.class)
    public ProblemDetail handleAuditCallerForbidden(AuditCallerForbiddenException ex) {
        return problem(HttpStatus.FORBIDDEN, FORBIDDEN, "Forbidden", "FORBIDDEN", NOT_PERMITTED_DETAIL);
    }

    /** Verification failures intentionally commit their attempt count, expiry, or reservation release. */
    @ExceptionHandler(EmailChangeVerificationException.class)
    public ProblemDetail handleEmailChangeVerification(EmailChangeVerificationException ex) {
        return problem(HttpStatus.CONFLICT, CONFLICT, "Conflicting state", ex.code(),
                "The verification could not be accepted.");
    }

    /** A root user must establish a fresh session before changing its own login email. */
    @ExceptionHandler(ReauthenticationRequiredException.class)
    public ResponseEntity<ProblemDetail> handleReauthenticationRequired(ReauthenticationRequiredException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .body(problem(HttpStatus.UNAUTHORIZED, SESSION_INVALID, "Reauthentication required",
                        "REAUTHENTICATION_REQUIRED", "Authenticate again before performing this operation."));
    }

    /** A password policy failure identifies the submitted replacement, not an account. */
    @ExceptionHandler(PasswordPolicyException.class)
    public ProblemDetail handlePasswordPolicy(PasswordPolicyException ex) {
        return problem(HttpStatus.BAD_REQUEST, VALIDATION, "Invalid password", "PASSWORD_POLICY_REJECTED",
                "The password does not meet the required policy.");
    }

    @ExceptionHandler(ResetCodeInvalidException.class)
    public ProblemDetail handleResetCodeInvalid(ResetCodeInvalidException ex) {
        return problem(HttpStatus.CONFLICT, CONFLICT, "Reset could not be completed", "RESET_CODE_INVALID",
                "The reset code could not be accepted.");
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
     * The actor's current role does not permit the operation on this target. Neither is named,
     * so a refusal cannot be used to map what a caller may not do, or to whom.
     */
    @ExceptionHandler(OperationNotPermittedException.class)
    public ProblemDetail handleNotPermitted(OperationNotPermittedException ex) {
        log.info("operation refused by permission policy: {}", ex.operation());
        return problem(HttpStatus.FORBIDDEN, FORBIDDEN, "Forbidden", "FORBIDDEN", NOT_PERMITTED_DETAIL);
    }

    /**
     * An unknown user - and, on a normal read, a deleted one. Both produce this same problem, so a
     * read never reveals that a deleted row exists.
     */
    @ExceptionHandler(UserNotFoundException.class)
    public ProblemDetail handleUserNotFound(UserNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, USER_NOT_FOUND, "User not found", "USER_NOT_FOUND", "The user was not found.");
    }

    /** An audit event ID with no record; the detail never echoes the ID. */
    @ExceptionHandler(AuditEventNotFoundException.class)
    public ProblemDetail handleAuditEventNotFound(AuditEventNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, AUDIT_EVENT_NOT_FOUND, "Audit event not found", "AUDIT_EVENT_NOT_FOUND",
                "The audit event was not found.");
    }

    /**
     * A mutation on a soft-deleted user, which is never modified, restored or re-enabled. Reached
     * only after the actor's permission to manage the target was confirmed.
     */
    @ExceptionHandler(UserDeletedException.class)
    public ProblemDetail handleUserDeleted(UserDeletedException ex) {
        return problem(HttpStatus.CONFLICT, USER_DELETED, "User deleted", "USER_DELETED", "The user has been deleted.");
    }

    /**
     * The login email is reserved. Reached only after the actor was confirmed as an administrator
     * allowed to create this role, so an Agent cannot use creation to probe which addresses exist.
     */
    @ExceptionHandler(EmailUnavailableException.class)
    public ProblemDetail handleEmailUnavailable(EmailUnavailableException ex) {
        return problem(HttpStatus.CONFLICT, EMAIL_UNAVAILABLE, "Email unavailable", "EMAIL_UNAVAILABLE",
                "The email address cannot be assigned to a new user.");
    }

    /**
     * The target's current status does not allow the lifecycle action: disabling a user who is not
     * active, or enabling one who is not disabled. Reached only after the actor was confirmed to manage
     * the target, and the status itself is still not named.
     */
    @ExceptionHandler(UserStatusConflictException.class)
    public ProblemDetail handleUserStatusConflict(UserStatusConflictException ex) {
        return problem(HttpStatus.CONFLICT, USER_STATUS_CONFLICT, "User status conflict", "USER_STATUS_CONFLICT",
                "The user's current status does not allow this operation.");
    }

    @ExceptionHandler(UserNotPendingException.class)
    public ProblemDetail handleUserNotPending(UserNotPendingException ex) {
        return problem(HttpStatus.CONFLICT, USER_NOT_PENDING, "User not pending", "USER_NOT_PENDING",
                "The user has no pending invitation.");
    }

    /** The caller has not finished password setup and authenticator enrolment; they stay pending. */
    @ExceptionHandler(OnboardingIncompleteException.class)
    public ProblemDetail handleOnboardingIncomplete(OnboardingIncompleteException ex) {
        return problem(HttpStatus.CONFLICT, ONBOARDING_INCOMPLETE, "Onboarding incomplete", "ONBOARDING_INCOMPLETE",
                "Password setup and authenticator enrolment are not both complete.");
    }

    /** Recovery guidance uses fixed classifications rather than provider error text. */
    @ExceptionHandler(MfaRecoveryIncompleteException.class)
    public ProblemDetail handleMfaRecoveryIncomplete(MfaRecoveryIncompleteException ex) {
        return problem(HttpStatus.CONFLICT, URI.create("urn:crm:problem:mfa-recovery-incomplete"),
                "Recovery could not be confirmed", ex.code(),
                "Recovery could not yet be confirmed. Follow the recovery screen for the next step.");
    }

    @ExceptionHandler(ClientTransitionUnavailableException.class)
    public ProblemDetail handleClientTransitionUnavailable(ClientTransitionUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, URI.create("urn:crm:problem:client-transition-unavailable"),
                "Handover service unavailable", "CLIENT_TRANSITION_UNAVAILABLE",
                "The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available.");
    }

    @ExceptionHandler(PromotionConflictException.class)
    public ProblemDetail handlePromotionConflict(PromotionConflictException ex) {
        return problem(HttpStatus.CONFLICT, CONFLICT, "Handover cannot proceed", "PROMOTION_CONFLICT",
                "Refresh the promotion status. Handover must be ready before completion, and completion cannot race cancellation.");
    }

    /** The receiving Agent is decided here, where the directory lives, not after the handover call. */
    @ExceptionHandler(IneligibleTransferTargetException.class)
    public ProblemDetail handleIneligibleTransferTarget(IneligibleTransferTargetException ex) {
        return problem(HttpStatus.CONFLICT, URI.create("urn:crm:problem:ineligible-transfer-target"),
                "Receiving Agent not eligible", "INELIGIBLE_TRANSFER_TARGET",
                "Choose a different Agent who is active and not the account being promoted.");
    }

    @ExceptionHandler(VerificationServiceUnavailableException.class)
    public ProblemDetail handleVerificationServiceUnavailable(VerificationServiceUnavailableException ex) {
        // Provider messages can contain resource identifiers. Log only the failure classification.
        log.warn("verification secret unavailable: {}", ex.getCause() == null ? "MISSING_VALUE" : ex.getCause().getClass().getSimpleName());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, URI.create("urn:crm:problem:verification-service-unavailable"),
                "Email verification unavailable", "VERIFICATION_SERVICE_UNAVAILABLE",
                "Email verification is unavailable. Contact your administrator to check the verification service before retrying.");
    }

    /** Provider-dependent flows remain blocked when the identity state cannot be read. */
    @ExceptionHandler(IdentityProviderUnavailableException.class)
    public ProblemDetail handleIdentityProviderUnavailable(IdentityProviderUnavailableException ex) {
        log.warn("identity provider unavailable: {}", ex.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, PROVIDER_UNAVAILABLE, "Identity provider unavailable",
                "IDENTITY_PROVIDER_UNAVAILABLE", "The request could not be verified. Try again.");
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
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(problem(HttpStatus.FORBIDDEN, FORBIDDEN, "Forbidden", "FORBIDDEN", NOT_PERMITTED_DETAIL));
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
