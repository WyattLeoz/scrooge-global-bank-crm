package com.scrooge.crm.engagementoutreach.domain.job;

/** Outcome of one scheduled job run. ABANDONED marks a run whose heartbeat went stale. */
public enum JobRunStatus {
    RUNNING, SUCCEEDED, FAILED, ABANDONED
}
