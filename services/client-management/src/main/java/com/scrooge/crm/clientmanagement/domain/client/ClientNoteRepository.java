package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientNoteRepository extends JpaRepository<ClientNote, UUID> {

    /** Pinned facts first, then the newest notes. */
    List<ClientNote> findByLegalEntityIdAndClientIdAndDeletedAtIsNullOrderByPinnedDescCreatedAtDesc(
        String legalEntityId,
        UUID clientId,
        Pageable pageable
    );

    Optional<ClientNote> findByLegalEntityIdAndClientIdAndNoteIdAndDeletedAtIsNull(
        String legalEntityId,
        UUID clientId,
        UUID noteId
    );

    long countByLegalEntityIdAndClientIdAndPinnedTrueAndDeletedAtIsNull(String legalEntityId, UUID clientId);

    /** Notes with a reminder date in the range, on the Agent's current, non-deleted clients. */
    @Query("""
        select new com.scrooge.crm.clientmanagement.domain.client.NoteReminder(
            n.noteId, n.clientId, c.firstName, c.lastName, n.body, n.remindOn)
        from ClientNote n, Client c
        where c.legalEntityId = n.legalEntityId and c.clientId = n.clientId
          and n.legalEntityId = :entity and c.owningAgentId = :agent and c.lifecycle <> :deleted
          and n.deletedAt is null and n.remindOn between :from and :to
        order by n.remindOn, n.createdAt
        """)
    List<NoteReminder> findReminders(
        @Param("entity") String legalEntityId,
        @Param("agent") String agentId,
        @Param("deleted") ClientLifecycle deleted,
        @Param("from") LocalDate from,
        @Param("to") LocalDate to,
        Pageable pageable
    );
}
