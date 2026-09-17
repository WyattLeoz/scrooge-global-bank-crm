package com.scrooge.crm.usermanagement.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Read-only boundary to the final immutable audit store. */
public interface AuditReadPort {
    Page<AuditEvent> list(Pageable pageable);
    Optional<AuditEvent> findById(UUID eventId);
}
