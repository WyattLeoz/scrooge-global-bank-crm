package com.scrooge.crm.clientmanagement.domain.shared;

import java.util.function.Supplier;

/**
 * Runs a query on the Aurora reader endpoint, in a read-only transaction of its own.
 *
 * <p>
 * The reader lags the writer by up to a few seconds, so this is only for reads that tolerate that:
 * transaction lists and client search. Never use it for a write, for a single-client read, or for a
 * read that decides access; those stay on the writer. Where no reader is configured the query runs on
 * the writer, joining the caller's transaction.
 */
public interface ReplicaReads {

    <T> T read(Supplier<T> query);

    /** Runs the query in place; for unit tests and contexts without a database. */
    static ReplicaReads direct() {
        return new ReplicaReads() {
            @Override
            public <T> T read(Supplier<T> query) {
                return query.get();
            }
        };
    }
}
