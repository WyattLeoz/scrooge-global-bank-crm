package com.scrooge.crm.clientmanagement.domain.transaction;

import java.util.Optional;

/**
 * Pages of a client's or an account's transaction history, kept for a short time so a page an Agent
 * opens again does not query Aurora again.
 *
 * <p>
 * A page is keyed by what it shows (client or account, filter, sort, page and size), never by who asked:
 * {@link TransactionQueryService} checks the caller's access before it looks here, on every request,
 * so a cached page is only ever returned to someone allowed to read it. The importer calls
 * {@link #invalidateAll()} after every run, which is the only time transactions change. The cache is
 * optional: when it is unavailable {@link #get} is empty and {@link #put} does nothing.
 */
public interface TransactionPageCache {

    Optional<TransactionPageResult> get(TransactionPageKey key);

    void put(TransactionPageKey key, TransactionPageResult page);

    /** Every cached page is stale: transactions were imported. */
    void invalidateAll();

    /** No cache: every read goes to the database. */
    static TransactionPageCache none() {
        return new TransactionPageCache() {
            @Override
            public Optional<TransactionPageResult> get(TransactionPageKey key) {
                return Optional.empty();
            }

            @Override
            public void put(TransactionPageKey key, TransactionPageResult page) {
            }

            @Override
            public void invalidateAll() {
            }
        };
    }
}
