package com.scrooge.crm.accountmanagement.domain;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AuditOutboxRepository extends JpaRepository<AuditOutbox, UUID> {
	List<AuditOutbox> findTop50ByDeliveredAtIsNullOrderByOccurredAtAsc();
	Optional<AuditOutbox> findByOperationIdAndActionAndActorSubject(String operationId, String action,
			String actorSubject);
}
