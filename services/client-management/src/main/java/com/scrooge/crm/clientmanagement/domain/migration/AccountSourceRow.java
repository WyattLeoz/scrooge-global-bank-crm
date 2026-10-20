package com.scrooge.crm.clientmanagement.domain.migration;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One immutable account record read from the retired Account Management source during the one-shot
 * account cutover. Identifiers, timestamps, version, currency, lifecycle state, and soft-deletion
 * state are carried verbatim so the target row is byte-identical for the digested fields.
 */
public record AccountSourceRow(
    String sourceSystem,
    String legalEntityId,
    UUID accountId,
    UUID clientId,
    String accountType,
    String accountStatus,
    LocalDate openingDate,
    BigDecimal initialDeposit,
    String currency,
    String branchId,
    Instant createdAt,
    Instant deletedAt,
    long recordVersion
) {
}
