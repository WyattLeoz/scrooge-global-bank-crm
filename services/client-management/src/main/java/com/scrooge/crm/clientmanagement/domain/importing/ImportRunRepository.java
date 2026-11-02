package com.scrooge.crm.clientmanagement.domain.importing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportRunRepository extends JpaRepository<ImportRun, UUID> {

    /**
     * Expired operational runs eligible for 30-day retention cleanup. Immutable audit records live
     * in separate append-only tables and are never selected here.
     */
    List<ImportRun> findByExpiresAtBefore(Instant cutoff);

    List<ImportRun> findByLegalEntityIdAndSourceSystemOrderByStartedAtDesc(String legalEntityId, String sourceSystem);

    Page<ImportRun> findByLegalEntityIdOrderByStartedAtDesc(String legalEntityId, Pageable pageable);

    Optional<ImportRun> findByRunIdAndLegalEntityId(UUID runId, String legalEntityId);
}
