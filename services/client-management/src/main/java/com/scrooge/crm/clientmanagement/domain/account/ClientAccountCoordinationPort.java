package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import java.time.Instant;
import java.util.UUID;

/**
 * Local replacement for Account Management's {@code ClientCoordinationPort}. Account creation now
 * resolves client eligibility, lifecycle reservations, and client-scoped authorization against
 * Client Management's own domain rather than an HTTP call to another service. The method shapes and
 * reason vocabulary are preserved so ported account behavior is unchanged.
 *
 * <p>The client-deletion guard reads active accounts through the local
 * {@link ActiveAccountQuery}. No standalone Account service or cross-service database write is
 * involved.
 */
public interface ClientAccountCoordinationPort {

    Eligibility checkEligibility(UUID clientId, String requestingActorId, String legalEntityId, String correlationId);

    Reservation acquireReservation(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        String idempotencyKey,
        String correlationId
    );

    void releaseReservation(UUID reservationId, String reason, String correlationId);

    void authorize(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        ClientAccessAction action,
        String correlationId
    );

    void authorizeRead(UUID clientId, Actor actor, String correlationId);

    record Eligibility(boolean eligible, String reason) {
    }

    record Reservation(UUID reservationId, String status, Instant expiresAt) {
    }
}
