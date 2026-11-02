package com.scrooge.crm.clientmanagement.domain.importing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ImportRunRepository extends JpaRepository<ImportRun, UUID> {

    /**
     * Expired operational runs eligible for 30-day retention cleanup. Immutable audit records live
     * in separate append-only tables and are never selected here.
     */
    List<ImportRun> findByExpiresAtBefore(Instant cutoff);

    List<ImportRun> findByLegalEntityIdAndSourceSystemOrderByStartedAtDesc(String legalEntityId, String sourceSystem);

    Page<ImportRun> findByLegalEntityIdOrderByStartedAtDesc(String legalEntityId, Pageable pageable);

    Optional<ImportRun> findByRunIdAndLegalEntityId(UUID runId, String legalEntityId);

    /** Runs still marked running; while the import lock is held, their runners have died. */
    List<ImportRun> findByLegalEntityIdAndSourceSystemAndStatus(String legalEntityId, String sourceSystem,
        ImportRunStatus status);

    /**
     * The runs, oldest first, that already imported a bank file with this SHA-256. Only a file read to
     * its end with some record used counts: a run that stopped early, failed, or was itself skipped
     * does not.
     */
    @Query("""
        select r.runId from ImportRun r
        where r.legalEntityId = :legalEntityId and r.sourceSystem = :sourceSystem
            and r.fileSha256 = :sha256 and r.runId <> :runId and r.failureStage is null
            and r.status in (com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus.SUCCEEDED,
                com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus.PARTIALLY_SUCCESSFUL)
        order by r.startedAt asc
        """)
    List<UUID> findImportedFileRuns(@Param("legalEntityId") String legalEntityId,
        @Param("sourceSystem") String sourceSystem, @Param("sha256") String sha256, @Param("runId") UUID runId);

    /** Whether a different bank file, by SHA-256, already imported under this name. */
    @Query("""
        select count(r) > 0 from ImportRun r
        where r.legalEntityId = :legalEntityId and r.sourceSystem = :sourceSystem
            and r.fileName = :fileName and r.fileSha256 is not null and r.fileSha256 <> :sha256
            and r.runId <> :runId and r.failureStage is null
            and r.status in (com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus.SUCCEEDED,
                com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus.PARTIALLY_SUCCESSFUL)
        """)
    boolean existsOtherFileNamed(@Param("legalEntityId") String legalEntityId,
        @Param("sourceSystem") String sourceSystem, @Param("fileName") String fileName,
        @Param("sha256") String sha256, @Param("runId") UUID runId);

    /**
     * Attempts at a bank file that stopped early (a skipped duplicate is not one): runs of this name
     * whose content matched, or was never read. Without a SHA-256, every early stop under the name
     * counts.
     */
    @Query("""
        select count(r) from ImportRun r
        where r.legalEntityId = :legalEntityId and r.sourceSystem = :sourceSystem
            and r.fileName = :fileName and r.failureStage is not null
            and r.status <> com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus.SKIPPED
            and (:sha256 is null or r.fileSha256 is null or r.fileSha256 = :sha256)
        """)
    long countStoppedAttempts(@Param("legalEntityId") String legalEntityId,
        @Param("sourceSystem") String sourceSystem, @Param("fileName") String fileName,
        @Param("sha256") String sha256);
}
