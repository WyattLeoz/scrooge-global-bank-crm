package com.scrooge.crm.accountmanagement.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AccountTokenValidatorTest {
	private final AccountTokenValidator validator = new AccountTokenValidator("human-client", "client-service");

	@Test
	void acceptsHumanTokenWithRequiredSessionClaims() {
		var token = jwt().subject("human-subject").claim("client_id", "human-client")
				.claim("custom:legal_entity_id", "SG").claim("origin_jti", "family")
				.claim("auth_time", Instant.parse("2026-09-20T10:00:00Z")).claim("token_use", "access").build();

		assertFalse(validator.validate(token).hasErrors());
	}

	@Test
	void acceptsOnlyConfiguredClientMachineWithInternalScope() {
		var token = jwt().claim("client_id", "client-service").claim("scope", "account-management/internal.access")
				.claim("token_use", "access").build();

		assertFalse(validator.validate(token).hasErrors());
	}

	@Test
	void rejectsWrongMachineClientOrMissingInternalScope() {
		var wrongClient = jwt().claim("client_id", "other-service").claim("scope", "account-management/internal.access")
				.claim("token_use", "access").build();
		var wrongScope = jwt().claim("client_id", "client-service").claim("scope", "accounts.read")
				.claim("token_use", "access").build();

		assertTrue(validator.validate(wrongClient).hasErrors());
		assertTrue(validator.validate(wrongScope).hasErrors());
	}

	private Jwt.Builder jwt() {
		return Jwt.withTokenValue("token").header("alg", "none").issuedAt(Instant.parse("2026-09-20T10:00:00Z"))
				.expiresAt(Instant.parse("2026-09-20T11:00:00Z"));
	}
}
