package com.scrooge.crm.transcription.api;

import com.scrooge.crm.transcription.domain.TranscriptionException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/**
 * Errors in the OpenAI shape the bot reads. The bot retries 429 and 5xx and gives up on other 4xx, so a request that can
 * never work is a 400 and a passing problem is a 429 or 503.
 */
@RestControllerAdvice
class ApiErrors {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(TranscriptionException.BadAudio.class)
    ResponseEntity<Map<String, Object>> badAudio(TranscriptionException.BadAudio e) {
        return error(HttpStatus.BAD_REQUEST, "invalid_request_error", e.getMessage());
    }

    @ExceptionHandler({MissingServletRequestPartException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Map<String, Object>> missing(Exception e) {
        return error(HttpStatus.BAD_REQUEST, "invalid_request_error", "Send the audio as the multipart part 'file'");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "invalid_request_error", "The audio is too large");
    }

    @ExceptionHandler(TranscriptionException.Busy.class)
    ResponseEntity<Map<String, Object>> busy(TranscriptionException.Busy e) {
        return error(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", e.getMessage());
    }

    @ExceptionHandler(TranscriptionException.Unavailable.class)
    ResponseEntity<Map<String, Object>> unavailable(TranscriptionException.Unavailable e) {
        // Counted as a 5xx on the notetaker dashboard, with the ERROR lines of anything unexpected.
        log.warn("Answered 503: {}", e.getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE, "server_error", e.getMessage());
    }

    static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message) {
        return ResponseEntity.status(status).body(Map.of("error", Map.of("message", message, "type", type)));
    }
}
