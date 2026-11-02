package com.scrooge.crm.clientmanagement.domain.importing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ImportRejectionRepository extends JpaRepository<ImportRejection, UUID> {

    /**
     * Expired rejections eligible for 30-day retention cleanup.
     */
    List<ImportRejection> findByExpiresAtBefore(Instant cutoff);

    List<ImportRejection> findByRunId(UUID runId);

    long countByRunId(UUID runId);

    Page<ImportRejection> findByRunIdOrderByOccurredAtAscRejectionIdAsc(UUID runId, Pageable pageable);

    /** A run's rejections by bank file line, those without a line last, then in the order rejected. */
    @Query(value = """
        select r from ImportRejection r where r.runId = :runId
        order by r.lineNumber asc nulls last, r.occurredAt asc, r.rejectionId asc
        """, countQuery = "select count(r) from ImportRejection r where r.runId = :runId")
    Page<ImportRejection> findRunRejectionsInLineOrder(@Param("runId") UUID runId, Pageable pageable);
}
