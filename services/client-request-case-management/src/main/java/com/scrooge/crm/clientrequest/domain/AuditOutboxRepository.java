package com.scrooge.crm.clientrequest.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditOutboxRepository extends JpaRepository<AuditOutbox, UUID> {

    List<AuditOutbox> findByStatusAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
            String status, Instant availableAt, Pageable pageable);

    boolean existsByIdempotencyKey(String idempotencyKey);
}
