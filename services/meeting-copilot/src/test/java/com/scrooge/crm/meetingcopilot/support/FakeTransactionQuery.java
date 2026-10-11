package com.scrooge.crm.meetingcopilot.support;

import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A FAKE {@link TransactionQueryPort}: whatever a test seeds, nothing from any transaction service. A
 * test using it exercises the copilot's own logic (selection, insights, unavailable reporting) and says
 * nothing about the real service - that is {@code RestTransactionQueryAdapterTest}'s job, against a
 * mocked HTTP boundary, and the live journeys' job against the local stand-in.
 *
 * <p>Test sources only; deliberately not a Spring bean, so a full-context test gets the real adapter
 * (unconfigured unless the test says otherwise).
 */
public final class FakeTransactionQuery implements TransactionQueryPort {

    private final boolean available;
    private final List<TransactionSummary> rows;
    private final RuntimeException failure;

    private int calls;
    private Instant lastSince;

    private FakeTransactionQuery(boolean available, List<TransactionSummary> rows, RuntimeException failure) {
        this.available = available;
        this.rows = List.copyOf(rows);
        this.failure = failure;
    }

    /** The transaction service is not configured: not offered, and asking anyway reads as "not connected". */
    public static FakeTransactionQuery notConfigured() {
        return new FakeTransactionQuery(false, List.of(), null);
    }

    public static FakeTransactionQuery returning(List<TransactionSummary> rows) {
        return new FakeTransactionQuery(true, rows, null);
    }

    /** Configured, but every read fails the way an unreachable or rejecting service would. */
    public static FakeTransactionQuery failing(RuntimeException failure) {
        return new FakeTransactionQuery(true, List.of(), failure);
    }

    @Override
    public List<TransactionSummary> summarize(UUID clientId, Instant since) {
        calls++;
        lastSince = since;
        if (!available) {
            throw new SourceUnavailableException(Reason.NOT_CONNECTED, "not configured");
        }
        if (failure != null) {
            throw failure;
        }
        return rows.stream().filter(row -> !row.occurredAt().isBefore(since)).toList();
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    public int calls() {
        return calls;
    }

    public Instant lastSince() {
        return lastSince;
    }
}
