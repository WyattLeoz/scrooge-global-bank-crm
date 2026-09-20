package com.scrooge.crm.accountmanagement.domain;

import java.time.Instant;
import java.util.UUID;

public interface ClientCoordinationPort {
	Eligibility checkEligibility(UUID clientId, AuthorizedActor actor, String correlationId);

	Reservation acquireReservation(UUID clientId, AuthorizedActor actor, String idempotencyKey, String correlationId);

	void commitReservation(UUID reservationId, String correlationId);

	void releaseReservation(UUID reservationId, String reason, String correlationId);

	void authorize(UUID clientId, AuthorizedActor actor, ClientAction action, String correlationId);

	enum ClientAction {
		READ_ACCOUNTS, DELETE_ACCOUNT
	}

	record Eligibility(boolean eligible, String reason, Instant checkedAt) {
	}

	record Reservation(UUID reservationId, String status, Instant expiresAt) {
	}
}
