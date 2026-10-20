package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Delivers import audit intent to the User Management-owned shared audit store using the canonical
 * cross-service envelope. Implementations translate {@link ImportAuditOutbox} rows into that
 * envelope; the deployment legal entity is supplied from trusted configuration.
 */
public interface ImportAuditDeliveryPort {

    void deliver(ImportAuditOutbox event, String legalEntityId);
}
