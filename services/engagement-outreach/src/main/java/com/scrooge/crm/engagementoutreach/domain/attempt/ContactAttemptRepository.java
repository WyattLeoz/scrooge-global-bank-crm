package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Attempts in one legal entity. A row the previous release wrote has no legal entity and counts
 * as the configured one ({@code coalesce}).
 */
public interface ContactAttemptRepository extends JpaRepository<ContactAttempt, UUID> {

    /** The idempotency lookup (uq_attempt_idempotency). */
    Optional<ContactAttempt> findByRecordedByAndIdempotencyKey(String recordedBy, String idempotencyKey);

    /** For the per-agent rate limit (ix_attempt_recorder). */
    @Query("""
            select count(a) from ContactAttempt a
            where a.recordedBy = :recordedBy and a.recordedAt > :since and coalesce(a.legalEntityId, :entity) = :entity""")
    long countRecordedSince(String recordedBy, Instant since, String entity);

    /** When the client's outbound attempts since {@code since} happened, oldest first (ix_attempt_client). */
    @Query("""
            select a.occurredAt from ContactAttempt a
            where a.clientId = :clientId and a.direction = :direction and a.occurredAt >= :since
              and coalesce(a.legalEntityId, :entity) = :entity
            order by a.occurredAt""")
    List<Instant> occurredSince(UUID clientId, Direction direction, Instant since, String entity);

    /** The client's latest attempt with this outcome, or null. */
    @Query("""
            select max(a.occurredAt) from ContactAttempt a
            where a.clientId = :clientId and a.outcome = :outcome and coalesce(a.legalEntityId, :entity) = :entity""")
    Instant lastOccurredAt(UUID clientId, Outcome outcome, String entity);

    /** Distinct clients this agent contacted in this direction since {@code since} (ix_attempt_agent). */
    @Query("""
            select count(distinct a.clientId) from ContactAttempt a
            where a.agentId = :agentId and a.direction = :direction and a.occurredAt >= :since
              and coalesce(a.legalEntityId, :entity) = :entity""")
    long countClientsContactedSince(String agentId, Direction direction, Instant since, String entity);
}
