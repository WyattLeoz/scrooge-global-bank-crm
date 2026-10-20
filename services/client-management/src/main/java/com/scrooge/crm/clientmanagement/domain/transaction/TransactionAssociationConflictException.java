package com.scrooge.crm.clientmanagement.domain.transaction;

/**
 * Raised when a source change attempts to move an existing bank transaction to a different client
 * or account. The CRM rejects the change for investigation rather than silently reassigning history.
 */
public class TransactionAssociationConflictException extends RuntimeException {

    public TransactionAssociationConflictException() {
        super("transaction client/account association is immutable");
    }
}
