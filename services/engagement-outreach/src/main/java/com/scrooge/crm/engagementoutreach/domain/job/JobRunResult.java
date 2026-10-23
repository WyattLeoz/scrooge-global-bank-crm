package com.scrooge.crm.engagementoutreach.domain.job;

import java.time.Duration;
import java.util.UUID;

/**
 * What one trigger of a scheduled job did.
 *
 * @param runId null unless the job actually ran
 * @param processed clients processed by this run (not counting those a resumed run had already done)
 */
public record JobRunResult(Status status, UUID runId, int processed, Duration took) {

    public enum Status {
        /** Ran to the end. */
        RAN,
        /** Stopped by an error; the next trigger resumes it. */
        FAILED,
        /** Another replica holds the job lock. */
        SKIPPED_LOCKED,
        /** Already succeeded today. */
        DEFERRED_STALE,
        ALREADY_DONE
    }

    public static JobRunResult skipped(Status status) {
        return new JobRunResult(status, null, 0, Duration.ZERO);
    }
}
