package com.scrooge.crm.clientmanagement.domain.security;

/**
 * A client-scoped operation the owning Agent is authorized to perform. Transaction reads add the
 * three history/detail actions required by Phase 3; the {@link ClientAccountAccessEvaluator}
 * permits administrators to read within the legal entity while retaining Agent ownership for writes.
 */
public enum ClientAccessAction {
    READ_ACCOUNTS,
    DELETE_ACCOUNT,
    RECORD_OUTREACH,
    READ_CLIENT_TRANSACTIONS,
    READ_ACCOUNT_TRANSACTIONS,
    READ_TRANSACTION;

    public boolean isReadOnly() {
        return switch (this) {
            case READ_ACCOUNTS, READ_CLIENT_TRANSACTIONS, READ_ACCOUNT_TRANSACTIONS, READ_TRANSACTION -> true;
            case DELETE_ACCOUNT, RECORD_OUTREACH -> false;
        };
    }
}
