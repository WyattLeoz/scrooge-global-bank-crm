package com.scrooge.crm.accountmanagement.api.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.accountmanagement.domain.AccountException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class GlobalExceptionHandlerTest {
	private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
	private final HttpServletRequest request = mock(HttpServletRequest.class);

	@BeforeEach
	void identifyRequest() {
		when(request.getRequestURI()).thenReturn("/api/v1/accounts/not-a-uuid");
	}

	@Test
	void malformedJsonHasAStableProblemResponse() {
		var problem = handler.malformedRequest(mock(HttpMessageNotReadableException.class), request);

		assertEquals(HttpStatus.BAD_REQUEST.value(), problem.getStatus());
		assertEquals("invalid-request", problem.getProperties().get("code"));
		assertEquals("Request is malformed or invalid", problem.getDetail());
	}

	@Test
	void missingAndInaccessibleAccountsAreIndistinguishable() {
		var missing = handler.account(new AccountException("account-not-found", "Account is unavailable"), request);
		var inaccessibleException = HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden",
				HttpHeaders.EMPTY, null, null);
		var inaccessible = handler.denied(inaccessibleException, request);

		assertEquals(HttpStatus.NOT_FOUND.value(), missing.getStatus());
		assertEquals(missing.getProperties().get("code"), inaccessible.getProperties().get("code"));
		assertEquals(missing.getDetail(), inaccessible.getDetail());
	}

	@Test
	void currentSessionDenialIsForbidden() {
		var problem = handler.account(new AccountException("user-unauthorized", "Session is not authorized"), request);

		assertEquals(HttpStatus.FORBIDDEN.value(), problem.getStatus());
		assertEquals("user-unauthorized", problem.getProperties().get("code"));
	}

	@Test
	void clientLifecycleConflictIsAStableConflict() {
		var problem = handler.lifecycle(
				HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY, null, null),
				request);

		assertEquals(HttpStatus.CONFLICT.value(), problem.getStatus());
		assertEquals("client-lifecycle-conflict", problem.getProperties().get("code"));
	}

	@Test
	void timeoutsOwnerFailuresAndMachineTokenFailuresAreDependencyUnavailable() {
		for (Exception failure : new Exception[]{new ResourceAccessException("timeout"),
				HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", HttpHeaders.EMPTY, null, null),
				new OAuth2AuthorizationException(new OAuth2Error("invalid_client"))}) {
			var problem = handler.dependencyFailure(failure, request);

			assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), problem.getStatus());
			assertEquals("dependency-unavailable", problem.getProperties().get("code"));
		}
	}
}
