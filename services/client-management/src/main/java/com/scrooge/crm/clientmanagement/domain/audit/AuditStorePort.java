package com.scrooge.crm.clientmanagement.domain.audit;

public interface AuditStorePort {

    void store(AuditEvent event);

    void store(AuthorizationAuditEvent event);
}
