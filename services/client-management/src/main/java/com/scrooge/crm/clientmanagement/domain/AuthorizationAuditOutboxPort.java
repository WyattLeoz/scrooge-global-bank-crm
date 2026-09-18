package com.scrooge.crm.clientmanagement.domain;

public interface AuthorizationAuditOutboxPort {

    void append(AuthorizationAuditEvent event);
}
