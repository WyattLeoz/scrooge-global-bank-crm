package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "Client lifecycle reservation details (zero PII)",
    requiredProperties = {"reservationId", "clientId", "legalEntityId", "status", "expiresAt", "createdAt"})
public record ReservationResponse(
    @Schema(description = "Unique identifier of the lifecycle reservation", example = "11111111-2222-3333-4444-555555555555")
    UUID reservationId,

    @Schema(description = "Target client identifier", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479")
    UUID clientId,

    @Schema(description = "Hosting legal entity identifier", example = "SG-TEST-ENTITY")
    String legalEntityId,

    @Schema(description = "Current status of the reservation (ACQUIRED, COMMITTED, RELEASED, EXPIRED)", example = "ACQUIRED")
    String status,

    @Schema(description = "Timestamp when the lease expires", example = "2026-09-19T03:00:30Z")
    Instant expiresAt,

    @Schema(description = "Timestamp when the reservation was acquired", example = "2026-09-19T03:00:00Z")
    Instant createdAt
) {

    public static ReservationResponse from(ClientLifecycleReservation reservation) {
        return new ReservationResponse(
            reservation.reservationId(),
            reservation.clientId(),
            reservation.legalEntityId(),
            reservation.status().name(),
            reservation.expiresAt(),
            reservation.createdAt()
        );
    }
}
