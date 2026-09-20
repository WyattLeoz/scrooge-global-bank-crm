package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.accountmanagement.domain.AccountException;
import com.scrooge.crm.accountmanagement.domain.AuthorizedActor;
import com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!local")
public class ClientServiceAdapter implements ClientCoordinationPort {
	private static final String REGISTRATION_ID = "client-management";
	private static final String PRINCIPAL = "account-management-service";
	private final RestClient client;

	public ClientServiceAdapter(@Qualifier("clientManagementRestClient") RestClient client) {
		this.client = client;
	}

	@Override
	public Eligibility checkEligibility(UUID clientId, AuthorizedActor actor, String correlationId) {
		var response = client.post().uri("/internal/v1/client-eligibility-checks")
				.header("X-Correlation-ID", correlationId).attributes(clientRegistrationId(REGISTRATION_ID))
				.attributes(principal(PRINCIPAL))
				.body(new ClientRequest(clientId, actor.userId().toString(), actor.request().legalEntityId()))
				.retrieve().body(EligibilityResponse.class);
		if (response == null)
			throw new IllegalStateException("Client eligibility response body is required");
		return new Eligibility(response.eligible(), response.reason(), response.checkedAt());
	}

	@Override
	public Reservation acquireReservation(UUID clientId, AuthorizedActor actor, String idempotencyKey,
			String correlationId) {
		var response = client.post().uri("/internal/v1/client-lifecycle-reservations")
				.header("X-Correlation-ID", correlationId).header("Idempotency-Key", idempotencyKey)
				.attributes(clientRegistrationId(REGISTRATION_ID)).attributes(principal(PRINCIPAL))
				.body(new ReservationRequest(clientId, actor.userId().toString(), actor.request().legalEntityId(), 30))
				.retrieve().body(ReservationResponse.class);
		if (response == null)
			throw new IllegalStateException("Client reservation response body is required");
		return new Reservation(response.reservationId(), response.status(), response.expiresAt());
	}

	@Override
	public void commitReservation(UUID reservationId, String correlationId) {
		client.post().uri("/internal/v1/client-lifecycle-reservations/{id}/commit", reservationId)
				.header("X-Correlation-ID", correlationId).attributes(clientRegistrationId(REGISTRATION_ID))
				.attributes(principal(PRINCIPAL)).retrieve().toBodilessEntity();
	}

	@Override
	public void releaseReservation(UUID reservationId, String reason, String correlationId) {
		client.post().uri("/internal/v1/client-lifecycle-reservations/{id}/release", reservationId)
				.header("X-Correlation-ID", correlationId).attributes(clientRegistrationId(REGISTRATION_ID))
				.attributes(principal(PRINCIPAL)).body(new ReleaseRequest(reason)).retrieve().toBodilessEntity();
	}

	@Override
	public void authorize(UUID clientId, AuthorizedActor actor, ClientAction action, String correlationId) {
		var response = client.post().uri("/internal/v1/client-access-decisions")
				.header("X-Correlation-ID", correlationId).attributes(clientRegistrationId(REGISTRATION_ID))
				.attributes(principal(PRINCIPAL))
				.body(new AccessRequest(clientId, actor.userId().toString(), actor.request().legalEntityId(), action))
				.retrieve().body(AccessResponse.class);
		if (response == null)
			throw new IllegalStateException("Client access response body is required");
		if (!response.allowed())
			throw new AccountException("client-not-found", "Client is unavailable");
	}

	private record ClientRequest(UUID clientId, String requestingActorId, String legalEntityId) {
	}

	private record EligibilityResponse(boolean eligible, String reason, Instant checkedAt) {
	}

	private record ReservationRequest(UUID clientId, String requestingActorId, String legalEntityId,
			int leaseDurationSeconds) {
	}

	private record ReservationResponse(UUID reservationId, String status, Instant expiresAt) {
	}

	private record ReleaseRequest(String reason) {
	}

	private record AccessRequest(UUID clientId, String requestingActorId, String legalEntityId, ClientAction action) {
	}

	private record AccessResponse(boolean allowed, String reason, Instant checkedAt) {
	}
}
