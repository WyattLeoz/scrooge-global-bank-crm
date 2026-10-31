package com.scrooge.crm.clientmanagement.domain.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
