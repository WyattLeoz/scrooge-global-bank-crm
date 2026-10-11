package com.scrooge.crm.documentverification.api;

import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ProblemAdvice {
    @ExceptionHandler(ApiFailure.class)
    ResponseEntity<ProblemDetail> api(ApiFailure error) { return problem(error.status, error.getMessage()); }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> large() { return problem(413, "Image too large"); }
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingRequestHeaderException.class,
        MissingServletRequestPartException.class})
    ResponseEntity<ProblemDetail> invalid() { return problem(400, "Invalid request"); }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> dependency() { return problem(503, "Service dependency unavailable"); }
    private ResponseEntity<ProblemDetail> problem(int status, String detail) {
        var body = ProblemDetail.forStatus(status); body.setDetail(detail);
        return ResponseEntity.status(status).body(body);
    }
}
