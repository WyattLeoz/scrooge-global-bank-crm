package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Read-only boundary to the final immutable audit store. */
public interface AuditReadPort {
    Page<AuditReadRecord> list(Pageable pageable);
    Optional<AuditReadRecord> findById(UUID eventId);
}
