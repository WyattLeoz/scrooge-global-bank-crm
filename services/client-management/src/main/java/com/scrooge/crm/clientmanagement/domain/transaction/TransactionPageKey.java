package com.scrooge.crm.clientmanagement.domain.transaction;

import java.util.Objects;
import java.util.UUID;

/**
 * What a page of transaction history shows. It names no caller: access is checked before the cache is
 * read (see {@link TransactionPageCache}).
 */
public record TransactionPageKey(
    String legalEntityId,
    String scope,
    UUID id,
    TransactionFilter filter,
    TransactionSort sort,
    int page,
    int size
) {

    public TransactionPageKey {
        Objects.requireNonNull(legalEntityId, "legal entity ID is required");
        Objects.requireNonNull(scope, "scope is required");
        Objects.requireNonNull(id, "client or account ID is required");
        Objects.requireNonNull(filter, "filter is required");
        Objects.requireNonNull(sort, "sort is required");
    }

    static TransactionPageKey client(String legalEntityId, UUID clientId, TransactionFilter filter,
                                     TransactionSort sort, int page, int size) {
        return new TransactionPageKey(legalEntityId, "client", clientId, filter, sort, page, size);
    }

    static TransactionPageKey account(String legalEntityId, UUID accountId, TransactionFilter filter,
                                      TransactionSort sort, int page, int size) {
        return new TransactionPageKey(legalEntityId, "account", accountId, filter, sort, page, size);
    }

    /** A stable text form, the same in every task, for the cache key. */
    public String canonical() {
        return String.join("|", legalEntityId, scope, id.toString(),
            String.valueOf(filter.status()), String.valueOf(filter.type()), String.valueOf(filter.from()),
            String.valueOf(filter.to()), String.valueOf(filter.transactionId()), sort.direction().name(),
            Integer.toString(page), Integer.toString(size));
    }
}
