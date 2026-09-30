package com.scrooge.crm.meetingcopilot.api.error;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessageNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportFailedException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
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

    /** A meeting, document or conversation message ID does not resolve to anything. */
    @ExceptionHandler({MeetingNotFoundException.class, DocumentNotFoundException.class, ConversationMessageNotFoundException.class})
    public ProblemDetail handleNotFound(Exception ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The requested resource was not found.");
        problem.setType(NOT_FOUND);
        problem.setTitle("Not found");
        return problem;
    }

    /**
     * Google rejected or failed the Docs upload (spec point 8) - surfaced, never a fake success.
     * Logs the document ID and the cause's type only: the cause's message can carry a response body.
     */
    @ExceptionHandler(GoogleDocsExportFailedException.class)
    public ProblemDetail handleGoogleDocsFailed(GoogleDocsExportFailedException ex) {
        log.error("Google Docs export failed for document {} ({})", ex.documentId(), ex.getCause().getClass().getSimpleName());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_GATEWAY, "Google Docs could not be reached or rejected the export - try again, or export the PDF.");
        problem.setType(BAD_GATEWAY);
        problem.setTitle("Google Docs export failed");
        return problem;
    }

    /** The Google Docs connector is switched off (spec point 8) - never a fake success. */
    @ExceptionHandler(GoogleDocsExportNotConfiguredException.class)
    public ProblemDetail handleGoogleDocsNotConfigured(GoogleDocsExportNotConfiguredException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_IMPLEMENTED, ex.getMessage());
        problem.setType(NOT_IMPLEMENTED);
        problem.setTitle("Not implemented");
        return problem;
    }

    /** PDF rendering failed - surfaced explicitly, never a silent or fake success (spec point 9). */
    @ExceptionHandler(PdfExportFailedException.class)
    public ProblemDetail handlePdfExportFailed(PdfExportFailedException ex) {
        log.error("PDF export failed for document {}", ex.documentId(), ex);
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

    /** Anything unhandled. The exception goes to the log; the caller gets nothing more specific. */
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
