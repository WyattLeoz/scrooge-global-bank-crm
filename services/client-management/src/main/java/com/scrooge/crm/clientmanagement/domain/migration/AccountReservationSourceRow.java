package com.scrooge.crm.clientmanagement.domain.migration;

import java.time.Instant;
import java.util.UUID;

/**
 * One reservation-commit coordination row read from the retired Account Management
 * {@code reservation_commit_outbox}, preserved verbatim so pending lifecycle reservations are still
 * resolved after the cutover.
 */
public record AccountReservationSourceRow(
    UUID commandId,
    UUID reservationId,
    String correlationId,
    Instant createdAt,
    Instant completedAt,
    int attempts
) {
}
