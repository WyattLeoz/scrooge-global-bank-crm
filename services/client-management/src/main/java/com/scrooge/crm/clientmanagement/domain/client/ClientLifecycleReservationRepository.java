package com.scrooge.crm.clientmanagement.domain.client;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientLifecycleReservationRepository extends JpaRepository<ClientLifecycleReservation, UUID> {

    Optional<ClientLifecycleReservation> findByLegalEntityIdAndIdempotencyKey(
        String legalEntityId,
        String idempotencyKey
    );

    Optional<ClientLifecycleReservation> findByReservationId(UUID reservationId);

    boolean existsByClientIdAndStatusAndExpiresAtAfter(
        UUID clientId,
        ReservationStatus status,
        Instant now
    );
}
