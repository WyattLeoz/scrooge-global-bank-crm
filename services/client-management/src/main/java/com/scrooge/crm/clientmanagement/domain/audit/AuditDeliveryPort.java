package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Delivers one kind of audit intent to the User Management-owned shared audit store using the
 * canonical cross-service envelope. Implementations translate the outbox row into that envelope; the
 * deployment legal entity is supplied from trusted configuration, never from the outbox row.
 */
public interface AuditDeliveryPort<T extends AuditDeliveryOutbox> {

    void deliver(T event, String legalEntityId);
}
