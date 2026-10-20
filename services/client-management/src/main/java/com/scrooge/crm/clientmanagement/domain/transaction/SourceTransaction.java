package com.scrooge.crm.clientmanagement.domain.transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A single transaction record supplied by the core-banking source before CRM persistence. All
 * fields are source-owned; the CRM assigns and retains only {@code transactionId}.
 */
public record SourceTransaction(
    String sourceSystem,
    String bankTransactionId,
    UUID clientId,
    UUID accountId,
    String legalEntityId,
    TransactionType type,
    BigDecimal amount,
    String currency,
    Instant occurredAt,
    TransactionStatus status,
    Instant sourceUpdatedAt
) {
}
