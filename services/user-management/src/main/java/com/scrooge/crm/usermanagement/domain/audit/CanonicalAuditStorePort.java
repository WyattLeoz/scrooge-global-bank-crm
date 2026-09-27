package com.scrooge.crm.usermanagement.domain.audit;

/** Append-only storage for canonical events from every approved CRM service. */
public interface CanonicalAuditStorePort {
    AuditDeliveryOutcome deliver(CanonicalAuditEvent event);
}
