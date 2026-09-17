package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import com.scrooge.crm.usermanagement.domain.AuditEvent;
import com.scrooge.crm.usermanagement.domain.AuditReadPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** Fails closed until UM-024 provides DynamoDB query indexes and the production reader. */
@Component
public class UnavailableAuditReadAdapter implements AuditReadPort {
    @Override public Page<AuditEvent> list(Pageable pageable) { throw new IllegalStateException("audit reads are not configured"); }
    @Override public Optional<AuditEvent> findById(UUID eventId) { throw new IllegalStateException("audit reads are not configured"); }
}
