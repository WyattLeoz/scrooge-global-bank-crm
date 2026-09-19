package com.scrooge.crm.clientmanagement.domain;

public interface AuditStorePort {

    void store(AuditEvent event);

    void store(AuthorizationAuditEvent event);
}
