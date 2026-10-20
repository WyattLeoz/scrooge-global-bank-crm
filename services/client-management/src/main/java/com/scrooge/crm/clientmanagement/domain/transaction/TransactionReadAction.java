package com.scrooge.crm.clientmanagement.domain.transaction;

/**
 * Audited transaction read operations. The stable action vocabulary is delivered through the
 * existing User Management audit path; a collection read records no transaction identifier.
 */
public enum TransactionReadAction {
    TRANSACTIONS_LISTED,
    TRANSACTION_READ
}
