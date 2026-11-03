package com.scrooge.crm.clientrequest.api.error;

import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseNotFoundException;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.CaseNotRepliableException;
import com.scrooge.crm.clientrequest.domain.context.ProfileUpdateException;
import com.scrooge.crm.clientrequest.domain.handover.CaseHandoverService;
import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteException;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryException;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerException;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.IllegalCaseTransitionException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String TYPE_ROOT = "https://api.scrooge.example/problems/";

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> handleBodyValidation(MethodArgumentNotValidException exception, HttpServletRequest request) {
        List<Map<String, String>> errors = exception.getBindingResult().getFieldErrors().stream()
            .map(error -> Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage())))
            .toList();
        return validation(errors, request);
    }

    @ExceptionHandler({HandlerMethodValidationException.class, ConstraintViolationException.class})
    ResponseEntity<ProblemDetail> handleParameterValidation(Exception exception, HttpServletRequest request) {
        return validation(List.of(Map.of("field", "request", "message", "A request parameter is out of range")), request);
    }

    @ExceptionHandler(CaseValidationException.class)
    ResponseEntity<ProblemDetail> handleDomainValidation(CaseValidationException exception, HttpServletRequest request) {
        return validation(List.of(Map.of("field", exception.field(), "message", exception.getMessage())), request);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> handleMalformed(Exception exception, HttpServletRequest request) {
        return validation(List.of(Map.of("field", "request", "message", "The request is malformed or has an unknown value")), request);
    }

    @ExceptionHandler(CaseNotFoundException.class)
    ResponseEntity<ProblemDetail> handleNotFound(CaseNotFoundException exception, HttpServletRequest request) {
        return respond(HttpStatus.NOT_FOUND, "case-not-found", "Case not found", exception.getMessage(), request);
    }

    @ExceptionHandler(CaseAccessDeniedException.class)
    ResponseEntity<ProblemDetail> handleAccessDenied(CaseAccessDeniedException exception, HttpServletRequest request) {
        return respond(HttpStatus.FORBIDDEN, "client-access-denied", "Client access denied", "You are not assigned to this client", request);
    }

    @ExceptionHandler(IllegalCaseTransitionException.class)
    ResponseEntity<ProblemDetail> handleIllegalTransition(IllegalCaseTransitionException exception, HttpServletRequest request) {
        return respond(HttpStatus.CONFLICT, "illegal-transition", "Illegal status change", exception.getMessage(), request);
    }

    @ExceptionHandler(CaseLockedException.class)
    ResponseEntity<ProblemDetail> handleLocked(CaseLockedException exception, HttpServletRequest request) {
        return respond(HttpStatus.CONFLICT, "case-locked", "Case is closed", exception.getMessage(), request);
    }

    @ExceptionHandler(CaseNotRepliableException.class)
    ResponseEntity<ProblemDetail> handleNotRepliable(CaseNotRepliableException exception, HttpServletRequest request) {
        return respond(HttpStatus.CONFLICT, "not-repliable", "No email thread", exception.getMessage(), request);
    }

    @ExceptionHandler(MailboxException.class)
    ResponseEntity<ProblemDetail> handleMailbox(MailboxException exception, HttpServletRequest request) {
        if (exception instanceof MailboxException.NotConfigured) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "gmail-not-configured", "Gmail is not set up", exception.getMessage(), request);
        }
        if (exception instanceof MailboxException.NotConnected) {
            return respond(HttpStatus.CONFLICT, "gmail-not-connected", "Gmail is not connected", exception.getMessage(), request);
        }
        if (exception instanceof MailboxException.Revoked) {
            return respond(HttpStatus.CONFLICT, "gmail-needs-reconnect", "Gmail needs reconnecting", exception.getMessage(), request);
        }
        if (exception instanceof MailboxException.DirectoryUnavailable) {
            // Logged with its cause where Client Management was called.
            return respond(HttpStatus.BAD_GATEWAY, "client-directory-unavailable", "Client list unavailable",
                "Your client list could not be read, so no emails were imported. Try again shortly.", request);
        }
        log.warn("gmail unavailable: {}", exception.getMessage());
        return respond(HttpStatus.BAD_GATEWAY, "gmail-unavailable", "Gmail is unavailable", "Gmail did not respond. Try again shortly.", request);
    }

    @ExceptionHandler(ProfileUpdateException.class)
    ResponseEntity<ProblemDetail> handleProfileUpdate(ProfileUpdateException exception, HttpServletRequest request) {
        String unchanged = " The case is still Approved and nothing was changed on the client.";
        return switch (exception.reason()) {
            case NOT_VISIBLE -> respond(HttpStatus.FORBIDDEN, "client-access-denied", "Client access denied",
                "Client Management does not let you change this client." + unchanged, request);
            case CONFLICT -> respond(HttpStatus.CONFLICT, "profile-update-conflict", "Client profile could not be updated",
                "The client's profile was changed meanwhile, or the new email or phone number belongs to another client. Review the client and try again." + unchanged, request);
            case REJECTED -> respond(HttpStatus.UNPROCESSABLE_ENTITY, "profile-update-rejected", "New details refused",
                "Client Management refused the new details. Check the address, name, phone and email formats." + unchanged, request);
            case UNAVAILABLE -> {
                log.warn("client profile update unavailable: {}", exception.getMessage());
                yield respond(HttpStatus.BAD_GATEWAY, "client-management-unavailable", "Client Management unavailable",
                    "The client's profile could not be updated. Try again shortly." + unchanged, request);
            }
        };
    }

    @ExceptionHandler(CaseHandoverService.AdminsOnly.class)
    ResponseEntity<ProblemDetail> handleHandoverAdminsOnly(CaseHandoverService.AdminsOnly exception, HttpServletRequest request) {
        return respond(HttpStatus.FORBIDDEN, "handover-admins-only", "Admins only", exception.getMessage(), request);
    }

    @ExceptionHandler(ClientOwnersPort.Unavailable.class)
    ResponseEntity<ProblemDetail> handleOwnersUnavailable(ClientOwnersPort.Unavailable exception, HttpServletRequest request) {
        log.warn("client owners unavailable: {}", exception.getMessage());
        return respond(HttpStatus.BAD_GATEWAY, "client-management-unavailable", "Client Management unavailable",
            "The clients' agents could not be read, so no cases were moved. Try again shortly.", request);
    }

    @ExceptionHandler(MeetingNoteException.class)
    ResponseEntity<ProblemDetail> handleMeetingNote(MeetingNoteException exception, HttpServletRequest request) {
        if (exception instanceof MeetingNoteException.ModelOff) {
            return respond(HttpStatus.CONFLICT, "meeting-notes-need-model", "Meeting notes need the model", exception.getMessage(), request);
        }
        return respond(HttpStatus.UNPROCESSABLE_ENTITY, "meeting-note-unprocessable", "Meeting note not added", exception.getMessage(), request);
    }

    @ExceptionHandler(ClientMemoryException.class)
    ResponseEntity<ProblemDetail> handleClientMemory(ClientMemoryException exception, HttpServletRequest request) {
        if (exception instanceof ClientMemoryException.ModelOff) {
            return respond(HttpStatus.CONFLICT, "client-memory-needs-model", "Client memory needs the model", exception.getMessage(), request);
        }
        if (exception instanceof ClientMemoryException.SpeechOff) {
            return respond(HttpStatus.CONFLICT, "client-memory-speech-off", "Speaking is switched off", exception.getMessage(), request);
        }
        if (exception instanceof ClientMemoryException.Unavailable) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "client-memory-model-unavailable", "Model unavailable", exception.getMessage(), request);
        }
        return respond(HttpStatus.UNPROCESSABLE_ENTITY, "client-memory-unreadable", "Could not read", exception.getMessage(), request);
    }

    @ExceptionHandler(NotetakerException.class)
    ResponseEntity<ProblemDetail> handleNotetaker(NotetakerException exception, HttpServletRequest request) {
        return switch (exception) {
            case NotetakerException.Off off -> respond(HttpStatus.CONFLICT, "notetaker-off", "The notetaker is off", off.getMessage(), request);
            case NotetakerException.NotFound notFound ->
                respond(HttpStatus.NOT_FOUND, "notetaker-not-found", "Notetaker not found", notFound.getMessage(), request);
            case NotetakerException.Busy busy -> respond(HttpStatus.CONFLICT, "notetaker-busy", "Notetaker busy", busy.getMessage(), request);
            case NotetakerException.Unavailable unavailable ->
                respond(HttpStatus.SERVICE_UNAVAILABLE, "notetaker-unavailable", "Notetaker unavailable", unavailable.getMessage(), request);
            case NotetakerException.NoTranscript none ->
                respond(HttpStatus.CONFLICT, "notetaker-no-transcript", "No transcript", none.getMessage(), request);
            default -> respond(HttpStatus.UNPROCESSABLE_ENTITY, "notetaker-not-offered", "Notetaker not offered", exception.getMessage(), request);
        };
    }

    @ExceptionHandler(MeetingSourceException.class)
    ResponseEntity<ProblemDetail> handleMeetingSource(MeetingSourceException exception, HttpServletRequest request) {
        if (exception instanceof MeetingSourceException.NotConnected) {
            return respond(HttpStatus.CONFLICT, "meeting-source-not-connected", "Meeting source not connected", exception.getMessage(), request);
        }
        log.warn("meeting source unavailable: {}", exception.getMessage());
        return respond(HttpStatus.SERVICE_UNAVAILABLE, "meeting-source-unavailable", "Meeting source unavailable", exception.getMessage(), request);
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    ResponseEntity<ProblemDetail> handleDependencyUnavailable(DependencyUnavailableException exception, HttpServletRequest request) {
        return respond(HttpStatus.SERVICE_UNAVAILABLE, "dependency-unavailable", "Dependency unavailable", exception.getMessage(), request);
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> handleConcurrentUpdate(ObjectOptimisticLockingFailureException exception, HttpServletRequest request) {
        return respond(HttpStatus.CONFLICT, "concurrent-update", "Case was changed elsewhere", "Reload the case and try again", request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), exception);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Unexpected error", "The request could not be processed", request);
    }

    private ResponseEntity<ProblemDetail> validation(List<Map<String, String>> errors, HttpServletRequest request) {
        ResponseEntity<ProblemDetail> response =
            respond(HttpStatus.BAD_REQUEST, "validation-error", "Request validation failed", "One or more fields are invalid", request);
        response.getBody().setProperty("errors", errors);
        return response;
    }

    private ResponseEntity<ProblemDetail> respond(HttpStatus status, String type, String title, String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_ROOT + type));
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        return ResponseEntity.status(status).body(problem);
    }
}