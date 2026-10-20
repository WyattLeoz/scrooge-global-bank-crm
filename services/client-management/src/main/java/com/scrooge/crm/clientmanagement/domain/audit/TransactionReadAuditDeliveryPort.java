package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Delivers transaction read audit intent to the User Management-owned shared audit store using the
 * canonical cross-service envelope. Implementations translate {@link TransactionReadAuditOutbox}
 * rows into that envelope; the deployment legal entity is supplied from trusted configuration.
 */
public interface TransactionReadAuditDeliveryPort {

    void deliver(TransactionReadAuditOutbox event, String legalEntityId);
}
