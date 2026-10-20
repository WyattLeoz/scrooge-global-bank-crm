package com.scrooge.crm.clientmanagement.api.error;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.api.dto.CreateAccountRequest;
import com.scrooge.crm.clientmanagement.domain.account.AccountException;
import com.scrooge.crm.clientmanagement.domain.client.ClientConflictException;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException;
import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.client.StaleClientVersionException;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionInaccessibleException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String TYPE_ROOT = "https://api.scrooge.example/problems/";

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
        MethodArgumentNotValidException exception,
        HttpServletRequest request
    ) {
        if (exception.getBindingResult().getTarget() instanceof CreateAccountRequest) {
            return accountInvalidRequest(request);
        }
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "validation-error", "Request validation failed", request);
        List<Map<String, String>> errors = exception.getBindingResult().getFieldErrors().stream()
            .map(this::safeFieldError)
            .toList();
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(ClientValidationException.class)
    ResponseEntity<ProblemDetail> handleClientValidation(
        ClientValidationException exception,
        HttpServletRequest request
    ) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "validation-error", "Request validation failed", request);
        problem.setProperty("errors", List.of(Map.of("field", exception.field(), "message", exception.getMessage())));
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> handleMalformed(HttpMessageNotReadableException exception, HttpServletRequest request) {
        if (isAccountRequest(request)) {
            return accountInvalidRequest(request);
        }
        return response(HttpStatus.BAD_REQUEST, "malformed-request", "Request body is malformed", request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException exception, HttpServletRequest request) {
        if (isAccountRequest(request)) {
            return accountInvalidRequest(request);
        }
        return response(HttpStatus.BAD_REQUEST, "malformed-request", "Request parameter is malformed", request);
    }

    @ExceptionHandler({
        org.springframework.web.bind.MissingRequestHeaderException.class,
        org.springframework.web.bind.ServletRequestBindingException.class
    })
    ResponseEntity<ProblemDetail> handleBindingException(Exception exception, HttpServletRequest request) {
        if (isAccountRequest(request)) {
            return accountInvalidRequest(request);
        }
        return response(HttpStatus.BAD_REQUEST, "malformed-request", "Required header or parameter is missing or invalid", request);
    }

    @ExceptionHandler(org.springframework.web.method.annotation.HandlerMethodValidationException.class)
    ResponseEntity<ProblemDetail> handleMethodValidation(
        org.springframework.web.method.annotation.HandlerMethodValidationException exception,
        HttpServletRequest request
    ) {
        if (isAccountRequest(request)) {
            return accountInvalidRequest(request);
        }
        return response(HttpStatus.BAD_REQUEST, "malformed-request", "Request parameter validation failed", request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> handleIllegalArgument(IllegalArgumentException exception, HttpServletRequest request) {
        if (isAccountRequest(request)) {
            return accountInvalidRequest(request);
        }
        return response(HttpStatus.BAD_REQUEST, "malformed-request", exception.getMessage() != null ? exception.getMessage() : "Request parameter is invalid", request);
    }

    @ExceptionHandler({ClientConflictException.class, DataIntegrityViolationException.class})
    ResponseEntity<ProblemDetail> handleConflict(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof ClientConflictException conflict
            ? conflict.getMessage()
            : "A unique or data integrity constraint was violated";
        return response(HttpStatus.CONFLICT, "resource-conflict", detail, request);
    }

    @ExceptionHandler(ClientNotFoundException.class)
    ResponseEntity<ProblemDetail> handleNotFound(ClientNotFoundException exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "client-not-found", "Client was not found", request);
    }

    /**
     * Maps ported Account failure codes onto the frozen Account problem surface. Absent, deleted,
     * and inaccessible resources are indistinguishable ({@code 404}); idempotency-key reuse and
     * idempotency-key conflicts are {@code 409}.
     */
    @ExceptionHandler(AccountException.class)
    ResponseEntity<ProblemDetail> handleAccount(AccountException exception, HttpServletRequest request) {
        return switch (exception.code()) {
            case "idempotency-conflict" ->
                response(HttpStatus.CONFLICT, "resource-conflict",
                    "The idempotency key was reused with a different request", request);
            case "user-unauthorized" ->
                response(HttpStatus.FORBIDDEN, "operation-forbidden", "The operation is not permitted", request);
            default ->
                response(HttpStatus.NOT_FOUND, "resource-not-found", "The requested resource was not found", request);
        };
    }

    /**
     * Maps absent, cross-client, cross-account, cross-entity, and unauthorized transaction lookups
     * onto the same non-disclosing {@code 404} representation as an absent resource.
     */
    @ExceptionHandler(TransactionInaccessibleException.class)
    ResponseEntity<ProblemDetail> handleTransactionInaccessible(
        TransactionInaccessibleException exception,
        HttpServletRequest request
    ) {
        return response(HttpStatus.NOT_FOUND, "resource-not-found", "The requested resource was not found", request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ProblemDetail> handleRouteNotFound(NoResourceFoundException exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "resource-not-found", "The requested resource was not found", request);
    }

    @ExceptionHandler(ClientForbiddenException.class)
    ResponseEntity<ProblemDetail> handleForbidden(ClientForbiddenException exception, HttpServletRequest request) {
        return response(HttpStatus.FORBIDDEN, "operation-forbidden", "The operation is not permitted", request);
    }

    /** The receiving Agent is not a current active Agent; a request payload can never choose one that is. */
    @ExceptionHandler(ClientOwnershipTargetIneligibleException.class)
    ResponseEntity<ProblemDetail> handleIneligibleTransferTarget(ClientOwnershipTargetIneligibleException exception,
            HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "ineligible-transfer-target",
                "The selected Agent cannot receive these clients", request);
    }

    @ExceptionHandler({StaleClientVersionException.class, ObjectOptimisticLockingFailureException.class})
    ResponseEntity<ProblemDetail> handleStale(RuntimeException exception, HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "stale-version", "The resource was modified by another request", request);
    }

    @ExceptionHandler({DependencyUnavailableException.class, com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException.class})
    ResponseEntity<ProblemDetail> handleDependency(RuntimeException exception, HttpServletRequest request) {
        String detail = isAccountRequest(request)
            ? "A required dependency is unavailable; no change was applied"
            : "A required dependency is unavailable";
        return response(HttpStatus.SERVICE_UNAVAILABLE, "dependency-unavailable", detail, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error(
            "Unexpected request failure correlationId={} failureType={}",
            correlationId(request),
            exception.getClass().getSimpleName()
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "An unexpected error occurred", request);
    }

    private Map<String, String> safeFieldError(FieldError fieldError) {
        Map<String, String> error = new LinkedHashMap<>();
        error.put("field", fieldError.getField());
        error.put("message", fieldError.getDefaultMessage() == null ? "is invalid" : fieldError.getDefaultMessage());
        return error;
    }

    private ResponseEntity<ProblemDetail> response(
        HttpStatus status,
        String code,
        String detail,
        HttpServletRequest request
    ) {
        return ResponseEntity.status(status).body(problem(status, code, detail, request));
    }

    private ResponseEntity<ProblemDetail> accountInvalidRequest(HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "invalid-request", "Request is malformed or invalid", request);
    }

    private boolean isAccountRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        // Transaction read routes are not Account operations, even when they are account-scoped, so
        // they use the malformed-request problem vocabulary instead of the frozen Account one.
        if (path.startsWith("/api/v1/transactions/") || path.endsWith("/transactions")) {
            return false;
        }
        return path.startsWith("/api/v1/accounts")
            || path.matches("/api/v1/clients/[^/]+/accounts");
    }

    private ProblemDetail problem(HttpStatus status, String code, String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_ROOT + code));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", correlationId(request));
        return problem;
    }

    private String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}
