package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Callbacks in one legal entity. */
public interface ScheduledCallbackRepository extends JpaRepository<ScheduledCallback, UUID> {

    /** The client's callback in this status; at most one is OPEN (uq_callback_one_open). */
    @Query("""
            select cb from ScheduledCallback cb
            where cb.clientId = :clientId and cb.status = :status and cb.legalEntityId = :entity""")
    List<ScheduledCallback> findForClient(UUID clientId, CallbackStatus status, String entity);

    default Optional<ScheduledCallback> findOpen(UUID clientId, String entity) {
        return findForClient(clientId, CallbackStatus.OPEN, entity).stream().findFirst();
    }

    /** One Agent's callbacks in this status due before {@code until}, soonest first (ix_callback_agent_due). */
    @Query("""
            select cb from ScheduledCallback cb
            where cb.agentId = :agentId and cb.status = :status and cb.dueAt < :until
              and cb.legalEntityId = :entity
            order by cb.dueAt, cb.callbackId""")
    List<ScheduledCallback> findDueBefore(String agentId, CallbackStatus status, Instant until, String entity,
            Pageable page);

    @Query("""
            select count(cb) from ScheduledCallback cb
            where cb.agentId = :agentId and cb.status = :status and cb.dueAt < :until
              and cb.legalEntityId = :entity""")
    long countDueBefore(String agentId, CallbackStatus status, Instant until, String entity);
}
