package com.scrooge.crm.accountmanagement.domain;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
public interface AuditOutboxRepository extends JpaRepository<AuditOutbox, UUID> {
	/**
	 * SKIP LOCKED lets concurrent tasks split the backlog instead of waiting behind
	 * one batch.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
	List<AuditOutbox> findTop50ByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
			AuditDeliveryStatus status, Instant readyAt);
	Optional<AuditOutbox> findByOperationIdAndActionAndActorId(String operationId, String action, String actorId);
	long countByDeliveryStatus(AuditDeliveryStatus status);
}
