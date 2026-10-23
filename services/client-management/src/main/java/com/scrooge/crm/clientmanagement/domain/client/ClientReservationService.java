package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
    private final Counter acquiredCounter;
    private final Counter committedCounter;
    private final Counter releasedCounter;
    private final Counter conflictCounter;

    public ClientReservationService(
        ClientLifecycleReservationRepository reservations,
        ClientRepository clients,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.reservations = reservations;
        this.clients = clients;
        this.clock = clock;
        this.acquiredCounter = meterRegistry.counter("crm.reservation.acquired");
        this.committedCounter = meterRegistry.counter("crm.reservation.committed");
        this.releasedCounter = meterRegistry.counter("crm.reservation.released");
        this.conflictCounter = meterRegistry.counter("crm.reservation.conflict");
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
            acquiredCounter.increment();
            return existing.get();
        }

        Instant now = clock.instant();

        // 2. Client existence and validation, under the client row lock shared with deletion
        Client client = clients.findWithLockByClientId(clientId)
            .orElseThrow(() -> {
                conflictCounter.increment();
                return DomainException.conflict("Client not found");
            });

        if (!legalEntityId.equals(client.legalEntityId())) {
            conflictCounter.increment();
            throw DomainException.conflict("Client belongs to a different legal entity");
        }

        if (!requestingActorId.equals(client.owningAgentId())) {
            conflictCounter.increment();
            throw DomainException.conflict("Client is not owned by requesting agent");
        }

        if (client.lifecycle() == ClientLifecycle.DELETED) {
            conflictCounter.increment();
            throw DomainException.conflict("Cannot acquire reservation on soft-deleted client");
        }

        if (client.lifecycle() == ClientLifecycle.INACTIVE) {
            conflictCounter.increment();
            throw DomainException.conflict("Cannot acquire reservation on inactive client");
        }

        if (client.verificationStatus() != VerificationStatus.APPROVED) {
            conflictCounter.increment();
            throw DomainException.conflict("Cannot acquire reservation on unverified client");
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

        ClientLifecycleReservation saved = reservations.saveAndFlush(reservation);
        acquiredCounter.increment();
        return saved;
    }

    @Transactional
    public ClientLifecycleReservation commitReservation(UUID reservationId) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId is required");
        }

        ClientLifecycleReservation reservation = reservations.findByReservationId(reservationId)
            .orElseThrow(DomainException::clientNotFound);

        Instant now = clock.instant();
        reservation.commit(now);
        ClientLifecycleReservation saved = reservations.saveAndFlush(reservation);
        committedCounter.increment();
        return saved;
    }

    @Transactional
    public ClientLifecycleReservation releaseReservation(UUID reservationId, String reason) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId is required");
        }

        ClientLifecycleReservation reservation = reservations.findByReservationId(reservationId)
            .orElseThrow(DomainException::clientNotFound);

        Instant now = clock.instant();
        reservation.release(reason, now);
        ClientLifecycleReservation saved = reservations.saveAndFlush(reservation);
        releasedCounter.increment();
        return saved;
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
