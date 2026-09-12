package com.scrooge.crm.accountmanagement.api.error;
import com.scrooge.crm.accountmanagement.domain.AccountException;import jakarta.servlet.http.HttpServletRequest;import java.net.URI;import org.springframework.http.*;import org.springframework.web.bind.MethodArgumentNotValidException;import org.springframework.web.bind.annotation.*;import org.springframework.web.client.*;
@RestControllerAdvice public class GlobalExceptionHandler {
  @ExceptionHandler(AccountException.class) ProblemDetail account(AccountException e,HttpServletRequest r){var status=e.code().equals("dependent-transactions")||e.code().equals("idempotency-conflict")?HttpStatus.CONFLICT:HttpStatus.NOT_FOUND;return problem(status,e.code(),e.getMessage(),r);}
  @ExceptionHandler(MethodArgumentNotValidException.class) ProblemDetail invalid(MethodArgumentNotValidException e,HttpServletRequest r){return problem(HttpStatus.BAD_REQUEST,"validation-failed","Request validation failed",r);}
  @ExceptionHandler({HttpClientErrorException.Forbidden.class,HttpClientErrorException.NotFound.class}) ProblemDetail denied(Exception e,HttpServletRequest r){return problem(HttpStatus.NOT_FOUND,"resource-unavailable","Resource is unavailable",r);}
  @ExceptionHandler(HttpClientErrorException.Conflict.class) ProblemDetail lifecycle(Exception e,HttpServletRequest r){return problem(HttpStatus.CONFLICT,"client-lifecycle-conflict","Client lifecycle prevents this operation",r);}
  @ExceptionHandler(ResourceAccessException.class) ProblemDetail unavailable(Exception e,HttpServletRequest r){return problem(HttpStatus.SERVICE_UNAVAILABLE,"dependency-unavailable","A required service is unavailable; retry later",r);}
  private ProblemDetail problem(HttpStatus s,String code,String detail,HttpServletRequest r){var p=ProblemDetail.forStatusAndDetail(s,detail);p.setType(URI.create("https://errors.scrooge.example/"+code));p.setTitle(s.getReasonPhrase());p.setInstance(URI.create(r.getRequestURI()));p.setProperty("code",code);return p;}
}
