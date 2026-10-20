package com.scrooge.crm.clientmanagement.domain.transaction;

import java.time.Instant;
import java.util.UUID;

/**
 * Optional transaction-history filters. {@code from} and {@code to} are inclusive ISO 8601 instants
 * over {@code occurredAt}; an inverted range is rejected so the API can return a stable {@code 400}
 * without touching the database. {@code transactionId} narrows a collection to a single transaction.
 */
public record TransactionFilter(
    TransactionStatus status,
    TransactionType type,
    Instant from,
    Instant to,
    UUID transactionId
) {

    public TransactionFilter {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be earlier than from");
        }
    }

    /** Filters that carry no transaction identifier (the common collection case). */
    public TransactionFilter(TransactionStatus status, TransactionType type, Instant from, Instant to) {
        this(status, type, from, to, null);
    }

    public static TransactionFilter none() {
        return new TransactionFilter(null, null, null, null, null);
    }
}
