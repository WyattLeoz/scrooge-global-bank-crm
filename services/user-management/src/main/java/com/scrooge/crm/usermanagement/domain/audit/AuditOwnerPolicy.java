package com.scrooge.crm.usermanagement.domain.audit;

/** Trusted deployment identity and bounded encrypted-payload policy. */
public interface AuditOwnerPolicy {
    String legalEntityId();
    int maxEncryptedPayloadBytes();
}
