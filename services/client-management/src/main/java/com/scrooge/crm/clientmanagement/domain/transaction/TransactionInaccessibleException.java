package com.scrooge.crm.clientmanagement.domain.transaction;

/**
 * The requested transaction resource is absent, belongs to another client, belongs to the wrong
 * account, belongs to another legal entity, or is not accessible to the assigned Agent. Callers
 * receive the same non-disclosing {@code 404} for every one of these conditions, so the API never
 * reveals which condition occurred.
 */
public class TransactionInaccessibleException extends RuntimeException {

    public TransactionInaccessibleException() {
        super("The requested transaction resource is not available");
    }
}
