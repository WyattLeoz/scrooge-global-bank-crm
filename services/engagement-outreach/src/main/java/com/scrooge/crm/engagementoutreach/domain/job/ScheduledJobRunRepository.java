package com.scrooge.crm.engagementoutreach.domain.job;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScheduledJobRunRepository extends JpaRepository<ScheduledJobRun, UUID> {

    /** The latest run of a job (ix_job_run_latest). */
    Optional<ScheduledJobRun> findFirstByJobNameOrderByStartedAtDesc(JobName jobName);

    Optional<ScheduledJobRun> findFirstByJobNameAndStatusOrderByFinishedAtDesc(JobName jobName, JobRunStatus status);

    boolean existsByJobNameAndStatusAndStartedAtGreaterThanEqual(JobName jobName, JobRunStatus status, Instant since);
}
