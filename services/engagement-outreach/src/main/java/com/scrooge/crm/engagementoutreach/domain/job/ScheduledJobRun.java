package com.scrooge.crm.engagementoutreach.domain.job;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Heartbeat and progress of one scheduled job run. A stale heartbeat reveals a dead run, and
 * {@code lastClientId} lets the next run resume where it stopped (spec §23).
 */
@Entity
@Table(name = "scheduled_job_run")
public class ScheduledJobRun {

    @Id
    private UUID runId;

    @Enumerated(EnumType.STRING)
    private JobName jobName;

    private Instant startedAt;

    private Instant heartbeatAt;

    private Instant finishedAt;

    @Enumerated(EnumType.STRING)
    private JobRunStatus status;

    /** Resume point. Batches run in client id order. */
    private UUID lastClientId;

    private int processedCount;

    /** Snapshot sync only: the {@code updatedSince} for the next run. */
    private Instant watermark;

    private String errorSummary;

    protected ScheduledJobRun() {
    }

    public ScheduledJobRun(UUID runId, JobName jobName, Instant startedAt) {
        this(runId, jobName, startedAt, null);
    }

    /** A run resuming after an earlier one stopped; {@code resumeAfter} is that run's last client. */
    public ScheduledJobRun(UUID runId, JobName jobName, Instant startedAt, UUID resumeAfter) {
        this.runId = runId;
        this.jobName = jobName;
        this.startedAt = startedAt;
        this.heartbeatAt = startedAt;
        this.status = JobRunStatus.RUNNING;
        this.lastClientId = resumeAfter;
    }

    /** Progress after a committed batch: the resume point moves forward. */
    public void heartbeat(UUID lastClientId, int processedCount, Instant now) {
        this.lastClientId = lastClientId;
        this.processedCount = processedCount;
        this.heartbeatAt = now;
    }

    public void succeed(Instant now) {
        finish(JobRunStatus.SUCCEEDED, now, null);
    }

    /** Stopped by an error; the next run resumes from {@code lastClientId}. */
    public void fail(Instant now, String errorSummary) {
        finish(JobRunStatus.FAILED, now, errorSummary);
    }

    /** Found RUNNING with nobody running it: its replica died. */
    public void abandon(Instant now) {
        finish(JobRunStatus.ABANDONED, now, "Replica stopped mid-run");
    }

    private void finish(JobRunStatus status, Instant now, String errorSummary) {
        this.status = status;
        this.finishedAt = now;
        this.heartbeatAt = now;
        this.errorSummary = errorSummary;
    }

    public UUID getRunId() {
        return runId;
    }

    public JobName getJobName() {
        return jobName;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getHeartbeatAt() {
        return heartbeatAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public JobRunStatus getStatus() {
        return status;
    }

    public UUID getLastClientId() {
        return lastClientId;
    }

    public int getProcessedCount() {
        return processedCount;
    }

    public Instant getWatermark() {
        return watermark;
    }

    public String getErrorSummary() {
        return errorSummary;
    }
}
