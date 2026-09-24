package com.scrooge.crm.accountmanagement.api.error;

import com.scrooge.crm.accountmanagement.domain.AccountException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {
	@ExceptionHandler(AccountException.class)
	ProblemDetail account(AccountException exception, HttpServletRequest request) {
		if (isUnavailableResource(exception.code())) {
			return problem(HttpStatus.NOT_FOUND, "resource-unavailable", "Resource is unavailable", request);
		}

		var status = switch (exception.code()) {
			case "dependent-transactions", "idempotency-conflict" -> HttpStatus.CONFLICT;
			case "user-unauthorized" -> HttpStatus.FORBIDDEN;
			default -> HttpStatus.NOT_FOUND;
		};
		return problem(status, exception.code(), exception.getMessage(), request);
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail invalidBody(MethodArgumentNotValidException exception, HttpServletRequest request) {
		return invalidRequest(request);
	}

	@ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
			ConstraintViolationException.class})
	ProblemDetail malformedRequest(Exception exception, HttpServletRequest request) {
		return invalidRequest(request);
	}

	@ExceptionHandler({HttpClientErrorException.Forbidden.class, HttpClientErrorException.NotFound.class})
	ProblemDetail denied(Exception exception, HttpServletRequest request) {
		return problem(HttpStatus.NOT_FOUND, "resource-unavailable", "Resource is unavailable", request);
	}

	@ExceptionHandler(HttpClientErrorException.Conflict.class)
	ProblemDetail lifecycle(Exception exception, HttpServletRequest request) {
		return problem(HttpStatus.CONFLICT, "client-lifecycle-conflict", "Client lifecycle prevents this operation",
				request);
	}

	@ExceptionHandler(ResourceAccessException.class)
	ProblemDetail unavailable(Exception exception, HttpServletRequest request) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "dependency-unavailable",
				"A required service is unavailable; retry later", request);
	}

	@ExceptionHandler({HttpClientErrorException.class, HttpServerErrorException.class,
			OAuth2AuthorizationException.class})
	ProblemDetail dependencyFailure(Exception exception, HttpServletRequest request) {
		return unavailable(exception, request);
	}

	private boolean isUnavailableResource(String code) {
		return "account-not-found".equals(code) || "client-not-found".equals(code);
	}

	private ProblemDetail invalidRequest(HttpServletRequest request) {
		return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Request is malformed or invalid", request);
	}

	private ProblemDetail problem(HttpStatus status, String code, String detail, HttpServletRequest request) {
		var problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(URI.create("https://errors.scrooge.example/" + code));
		problem.setTitle(status.getReasonPhrase());
		problem.setInstance(URI.create(request.getRequestURI()));
		problem.setProperty("code", code);
		return problem;
	}
}
