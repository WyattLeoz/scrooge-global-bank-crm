package com.scrooge.crm.usermanagement.domain.audit;


/**
 * How an audited operation ended.
 *
 * <p>A closed vocabulary, unlike {@link AuditAction} which grows with each
 * workflow. User Management's own events use only {@link #SUCCEEDED},
 * {@link #DENIED} and {@link #FAILED}, and its outbox holds them as a CHECK
 * constraint. {@link #PARTIALLY_SUCCESSFUL} arrives only through canonical
 * ingestion, from a transaction import run that kept some records and rejected
 * others.
 *
 * <p>There is deliberately no {@code NO_OP} constant: a no-op update produces no
 * audit event at all (Q&amp;A LCC15), so the absence of a record is the
 * representation. A constant here would invite writing one.
 */
public enum AuditOutcome {

    /** The business change was applied and committed. */
    SUCCEEDED,

    /** The operation was refused by an authorisation or lifecycle rule. */
    DENIED,

    /** The operation was attempted and could not be completed. */
    FAILED,

    /** Part of the operation was applied and committed, and the rest was rejected or failed. */
    PARTIALLY_SUCCESSFUL;

    /** Whether this outcome records a change that actually reached the database. */
    public boolean changedState() {
        return this == SUCCEEDED || this == PARTIALLY_SUCCESSFUL;
    }
}
