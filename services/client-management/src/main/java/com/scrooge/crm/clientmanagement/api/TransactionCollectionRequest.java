package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionFilter;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionSort;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.time.Instant;
import java.util.UUID;

/**
 * Parsed and validated transaction-collection query parameters, shared by the client- and
 * account-history routes so pagination bounds, sort validation, and filter construction are defined
 * once and cannot drift between the two endpoints. Invalid input throws
 * {@link IllegalArgumentException}, which the API maps to a stable {@code 400}.
 */
record TransactionCollectionRequest(
    int page,
    int size,
    TransactionSort sort,
    TransactionFilter filter
) {

    static final int DEFAULT_SIZE = 50;
    static final int MAX_SIZE = 100;

    static TransactionCollectionRequest parse(
        int page,
        int size,
        String sort,
        TransactionStatus status,
        TransactionType type,
        Instant from,
        Instant to,
        UUID transactionId
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be greater than or equal to 0");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        return new TransactionCollectionRequest(
            page,
            size,
            TransactionSort.parse(sort),
            new TransactionFilter(status, type, from, to, transactionId)
        );
    }
}
