package com.scrooge.crm.clientmanagement.domain.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Operational import-run record. Retained for 30 days via {@code expiresAt}, then purged by the
 * maintenance job; this is not a security audit record.
 */
@Entity
@Table(name = "import_run")
public class ImportRun {

    public static final Duration RETENTION = Duration.ofDays(30);

    @Id
    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "cursor_before", length = 512)
    private String cursorBefore;

    @Column(name = "cursor_after", length = 512)
    private String cursorAfter;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ImportRunStatus status;

    @Column(name = "processed_count", nullable = false)
    private int processedCount;

    @Column(name = "accepted_count", nullable = false)
    private int acceptedCount;

    @Column(name = "rejected_count", nullable = false)
    private int rejectedCount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_stage", length = 16)
    private ImportFailure.Stage failureStage;

    @Column(name = "failure_category", length = 64)
    private String failureCategory;

    @Column(name = "failure_detail", length = ImportFailure.MAX_DETAIL_LENGTH)
    private String failureDetail;

    @Column(name = "failed_page_index")
    private Integer failedPageIndex;

    protected ImportRun() {
    }

    public ImportRun(String sourceSystem, String legalEntityId, String cursorBefore, Instant startedAt) {
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("source system is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (startedAt == null) {
            throw new IllegalArgumentException("start instant is required");
        }
        this.runId = UUID.randomUUID();
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.cursorBefore = cursorBefore;
        this.startedAt = startedAt;
        this.status = ImportRunStatus.RUNNING;
        this.expiresAt = startedAt.plus(RETENTION);
    }

    public void recordPage(int processed, int accepted, int rejected, String cursorAfter) {
        this.processedCount += processed;
        this.acceptedCount += accepted;
        this.rejectedCount += rejected;
        this.cursorAfter = cursorAfter;
    }

    public void complete(ImportRunStatus terminalStatus, Instant at) {
        if (terminalStatus == ImportRunStatus.RUNNING) {
            throw new IllegalArgumentException("terminal status must not be RUNNING");
        }
        this.status = terminalStatus;
        this.completedAt = at;
    }

    public void recordFailure(ImportFailure failure) {
        this.failureStage = failure.stage();
        this.failureCategory = failure.category();
        this.failureDetail = failure.detail();
        this.failedPageIndex = failure.pageIndex();
    }

    /** Why the run stopped early, or empty when it ran to its end. */
    public Optional<ImportFailure> failure() {
        return failureStage == null
            ? Optional.empty()
            : Optional.of(new ImportFailure(failureStage, failureCategory, failureDetail,
                failedPageIndex == null ? 0 : failedPageIndex));
    }

    public UUID runId() {
        return runId;
    }

    public String sourceSystem() {
        return sourceSystem;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String cursorBefore() {
        return cursorBefore;
    }

    public String cursorAfter() {
        return cursorAfter;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant completedAt() {
        return completedAt;
    }

    public ImportRunStatus status() {
        return status;
    }

    public int processedCount() {
        return processedCount;
    }

    public int acceptedCount() {
        return acceptedCount;
    }

    public int rejectedCount() {
        return rejectedCount;
    }

    public Instant expiresAt() {
        return expiresAt;
    }
}
