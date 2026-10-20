package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Delivers account audit intent to the User Management-owned shared audit store using the canonical
 * cross-service envelope. Implementations translate {@link AccountAuditOutbox} rows into that
 * envelope; the deployment legal entity is supplied from trusted configuration, never from the
 * outbox row.
 */
public interface AccountAuditDeliveryPort {

    void deliver(AccountAuditOutbox event, String legalEntityId);
}
