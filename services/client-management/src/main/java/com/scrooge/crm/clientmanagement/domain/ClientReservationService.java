package com.scrooge.crm.clientmanagement.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClientReservationService {

    private final ClientLifecycleReservationRepository reservations;
    private final ClientRepository clients;
    private final Clock clock;

    public ClientReservationService(
        ClientLifecycleReservationRepository reservations,
        ClientRepository clients,
        Clock clock
    ) {
        this.reservations = reservations;
        this.clients = clients;
        this.clock = clock;
    }

    @Transactional
    public ClientLifecycleReservation acquireReservation(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        int leaseDurationSeconds,
        String idempotencyKey
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }

        // 1. Idempotency Check: if already acquired with this idempotency key in the entity, return it
        Optional<ClientLifecycleReservation> existing = reservations
            .findByLegalEntityIdAndIdempotencyKey(legalEntityId, idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        Instant now = clock.instant();

        // 2. Client existence and validation
        Client client = clients.findByClientId(clientId)
            .orElseThrow(() -> new ClientConflictException("Client not found"));

        if (!legalEntityId.equals(client.legalEntityId())) {
            throw new ClientConflictException("Client belongs to a different legal entity");
        }

        if (!requestingActorId.equals(client.owningAgentId())) {
            throw new ClientConflictException("Client is not owned by requesting agent");
        }

        if (client.lifecycle() == ClientLifecycle.DELETED) {
            throw new ClientConflictException("Cannot acquire reservation on soft-deleted client");
        }

        if (client.lifecycle() == ClientLifecycle.INACTIVE) {
            throw new ClientConflictException("Cannot acquire reservation on inactive client");
        }

        if (client.verificationStatus() != VerificationStatus.APPROVED) {
            throw new ClientConflictException("Cannot acquire reservation on unverified client");
        }

        // 3. Persist reservation
        UUID reservationId = UUID.randomUUID();
        ClientLifecycleReservation reservation = new ClientLifecycleReservation(
            reservationId,
            clientId,
            legalEntityId,
            requestingActorId,
            idempotencyKey,
            leaseDurationSeconds,
            now
        );

        return reservations.saveAndFlush(reservation);
    }

    @Transactional
    public ClientLifecycleReservation commitReservation(UUID reservationId) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId is required");
        }

        ClientLifecycleReservation reservation = reservations.findByReservationId(reservationId)
            .orElseThrow(ClientNotFoundException::new);

        Instant now = clock.instant();
        reservation.commit(now);
        return reservations.saveAndFlush(reservation);
    }

    @Transactional
    public ClientLifecycleReservation releaseReservation(UUID reservationId, String reason) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId is required");
        }

        ClientLifecycleReservation reservation = reservations.findByReservationId(reservationId)
            .orElseThrow(ClientNotFoundException::new);

        Instant now = clock.instant();
        reservation.release(reason, now);
        return reservations.saveAndFlush(reservation);
    }

    @Transactional(readOnly = true)
    public boolean hasActiveReservations(UUID clientId) {
        if (clientId == null) {
            return false;
        }
        Instant now = clock.instant();
        return reservations.existsByClientIdAndStatusAndExpiresAtAfter(
            clientId,
            ReservationStatus.ACQUIRED,
            now
        );
    }
}
