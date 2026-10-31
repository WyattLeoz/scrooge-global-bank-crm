package com.scrooge.crm.clientmanagement.domain.client;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientReminderStateRepository extends JpaRepository<ClientReminderState, ClientReminderState.Key> {

    /** States on the Agent's current, non-deleted clients that are snoozed or changed since {@code since}. */
    @Query("""
        select s from ClientReminderState s, Client c
        where c.legalEntityId = s.id.legalEntityId and c.clientId = s.id.clientId
          and s.id.legalEntityId = :entity and c.owningAgentId = :agent and c.lifecycle <> :deleted
          and (s.status = :snoozed or s.updatedAt >= :since)
        order by s.updatedAt desc
        """)
    List<ClientReminderState> findForAgent(
        @Param("entity") String legalEntityId,
        @Param("agent") String agentId,
        @Param("deleted") ClientLifecycle deleted,
        @Param("snoozed") ReminderStatus snoozed,
        @Param("since") Instant since,
        Pageable pageable
    );
}
