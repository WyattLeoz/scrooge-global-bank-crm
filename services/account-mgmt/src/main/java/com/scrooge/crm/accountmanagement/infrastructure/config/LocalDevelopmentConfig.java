package com.scrooge.crm.accountmanagement.infrastructure.config;

import com.scrooge.crm.accountmanagement.domain.*;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@Profile("local")
@EnableMethodSecurity
public class LocalDevelopmentConfig {
	public static final UUID DEMO_CLIENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

	@Bean
	SecurityFilterChain localChain(HttpSecurity http) throws Exception {
		return http.csrf(c -> c.disable())
				.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/**", "/accounts.html", "/account-ui/**")
						.permitAll().anyRequest().authenticated())
				.oauth2ResourceServer(o -> o.jwt(j -> {
				})).build();
	}

	@Bean
	JwtDecoder localDecoder() {
		return token -> Jwt.withTokenValue(token).header("alg", "local-only").subject("local-agent")
				.issuedAt(Instant.now().minusSeconds(60)).expiresAt(Instant.now().plusSeconds(3600))
				.claim("scope", "accounts.read accounts.write account-management/internal.access")
				.claim("token_use", "access").claim("client_id", "local-client")
				.claim("custom:legal_entity_id", "sg-local").claim("origin_jti", "local-session")
				.claim("auth_time", Instant.now().minusSeconds(60)).build();
	}

	@Bean
	CurrentUserAuthorizationPort localUsers() {
		return (actor, activityEligible) -> new AuthorizedActor(
				UUID.nameUUIDFromBytes(actor.subject().getBytes(StandardCharsets.UTF_8)), "AGENT", "ACTIVE", actor);
	}

	@Bean
	ClientCoordinationPort localClients() {
		return new ClientCoordinationPort() {
			private void requireDemo(UUID clientId) {
				if (!DEMO_CLIENT_ID.equals(clientId))
					throw new AccountException("client-not-found", "Client is unavailable");
			}

			@Override
			public Eligibility checkEligibility(UUID clientId, AuthorizedActor actor, String correlationId) {
				requireDemo(clientId);
				return new Eligibility(true, null, Instant.now());
			}

			@Override
			public Reservation acquireReservation(UUID clientId, AuthorizedActor actor, String idempotencyKey,
					String correlationId) {
				requireDemo(clientId);
				return new Reservation(UUID.randomUUID(), "ACQUIRED", Instant.now().plusSeconds(30));
			}

			@Override
			public void commitReservation(UUID reservationId, String correlationId) {
			}

			@Override
			public void releaseReservation(UUID reservationId, String reason, String correlationId) {
			}

			@Override
			public void authorize(UUID clientId, AuthorizedActor actor, ClientAction action, String correlationId) {
				requireDemo(clientId);
			}
		};
	}

	@Bean
	TransactionReferencePort localTransactions() {
		return (accountId, token, correlation) -> false;
	}

	@Bean
	AuditDeliveryPort localAudit() {
		return event -> AuditDeliveryOutcome.ACCEPTED;
	}
}
