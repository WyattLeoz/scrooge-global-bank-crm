package com.scrooge.crm.meetingcopilot.api.error;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessageNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import com.scrooge.crm.meetingcopilot.domain.generation.PdfExportFailedException;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.review.IllegalDocumentTransitionException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns exceptions into RFC 9457 problem responses. Controllers throw; they
 * never build an error body, matching user-management's
 * {@code GlobalExceptionHandler}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final URI VALIDATION = URI.create("urn:crm:problem:validation-failed");
    private static final URI FORBIDDEN = URI.create("urn:crm:problem:forbidden");
    private static final URI NOT_FOUND = URI.create("urn:crm:problem:not-found");
    private static final URI CONFLICT = URI.create("urn:crm:problem:conflicting-state");
    private static final URI INTERNAL = URI.create("urn:crm:problem:internal-error");
    private static final URI NOT_IMPLEMENTED = URI.create("urn:crm:problem:not-implemented");
    private static final URI BAD_GATEWAY = URI.create("urn:crm:problem:upstream-failed");
    private static final URI UNAVAILABLE = URI.create("urn:crm:problem:dependency-unavailable");

    /** Request body failed validation. Names which fields, since the caller supplied them. */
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

    /** Invariant 1: the calling Agent is not currently assigned this client. Detail names neither. */
    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex) {
        log.info("access denied for agent {} on client {}", ex.agentId(), ex.clientId());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.FORBIDDEN, "The caller is not authorized for this client.");
        problem.setType(FORBIDDEN);
        problem.setTitle("Forbidden");
        return problem;
    }

    /**
     * A CRM service could not give a trustworthy answer. The access check fails
     * closed - the caller gets "try again", never a guess in either direction.
     * Logs the message only: the cause can carry a response body.
     */
    @ExceptionHandler(CrmUnavailableException.class)
    public ProblemDetail handleCrmUnavailable(CrmUnavailableException ex) {
        log.warn("crm unavailable: {}", ex.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "The client records service could not be reached - try again shortly.");
        problem.setType(UNAVAILABLE);
        problem.setTitle("Service unavailable");
        return problem;
    }

    /** A meeting, chat, document or conversation message ID does not resolve to anything. */
    @ExceptionHandler({
        MeetingNotFoundException.class, DocumentNotFoundException.class, ConversationMessageNotFoundException.class,
        ChatNotFoundException.class})
    public ProblemDetail handleNotFound(Exception ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The requested resource was not found.");
        problem.setType(NOT_FOUND);
        problem.setTitle("Not found");
        return problem;
    }

    /** The id in a connector URL names no connector. */
    @ExceptionHandler(ConnectorException.UnknownConnectorException.class)
    public ProblemDetail handleUnknownConnector(ConnectorException.UnknownConnectorException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(NOT_FOUND);
        problem.setTitle("Not found");
        return problem;
    }

    /** This deployment has no OAuth client for the provider, so it cannot be connected here - never a fake connect. */
    @ExceptionHandler(ConnectorException.NotConfiguredException.class)
    public ProblemDetail handleConnectorNotConfigured(ConnectorException.NotConfiguredException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_IMPLEMENTED, ex.getMessage());
        problem.setType(NOT_IMPLEMENTED);
        problem.setTitle("Not implemented");
        return problem;
    }

    /** PDF rendering failed - surfaced explicitly, never a silent or fake success (spec point 9). */
    @ExceptionHandler(PdfExportFailedException.class)
    public ProblemDetail handlePdfExportFailed(PdfExportFailedException ex) {
        // The id only: the adapter has already logged the failure's classes, and the throwable's messages can quote the document.
        log.error("PDF export failed for document {}", ex.documentId());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "PDF export failed - edit the document and try again.");
        problem.setType(INTERNAL);
        problem.setTitle("PDF export failed");
        return problem;
    }

    /** A review action was attempted from a status that does not permit it. */
    @ExceptionHandler(IllegalDocumentTransitionException.class)
    public ProblemDetail handleIllegalTransition(IllegalDocumentTransitionException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "cannot " + ex.action() + " a document in status " + ex.fromStatus());
        problem.setType(CONFLICT);
        problem.setTitle("Conflicting state");
        return problem;
    }

    /**
     * A path variable or body the caller got wrong (an id that is not a UUID, JSON that does not parse). The
     * caller's mistake, so a 400 - never a 500 that would read as a server fault. Fixed text: it does not echo
     * what was sent.
     */
    @ExceptionHandler({TypeMismatchException.class, HttpMessageNotReadableException.class})
    public ProblemDetail handleMalformedRequest(Exception ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request is malformed.");
        problem.setType(VALIDATION);
        problem.setTitle("Malformed request");
        return problem;
    }

    /**
     * Anything unhandled. Spring MVC's own client errors (unknown path, wrong method, missing parameter) already
     * carry the right status and are passed through as such; everything else goes to the log and the caller
     * gets nothing more specific than a 500.
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        if (ex instanceof ErrorResponse errorResponse) {
            return errorResponse.getBody();
        }
        log.error("unhandled exception", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
        problem.setType(INTERNAL);
        problem.setTitle("Internal error");
        return problem;
    }
}
