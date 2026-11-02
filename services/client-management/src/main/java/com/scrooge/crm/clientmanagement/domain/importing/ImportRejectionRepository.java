package com.scrooge.crm.clientmanagement.domain.importing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportRejectionRepository extends JpaRepository<ImportRejection, UUID> {

    /**
     * Expired rejections eligible for 30-day retention cleanup.
     */
    List<ImportRejection> findByExpiresAtBefore(Instant cutoff);

    List<ImportRejection> findByRunId(UUID runId);

    long countByRunId(UUID runId);

    Page<ImportRejection> findByRunIdOrderByOccurredAtAscRejectionIdAsc(UUID runId, Pageable pageable);
}
