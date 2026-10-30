package com.scrooge.crm.engagementoutreach.domain.workflow;

import java.time.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Explicit local demo only. Offset intentionally resets on process restart; due times remain
 * durable.
 */
public final class WorkflowDemoClock extends Clock {
    private final Clock base;
    private final AtomicReference<Duration> offset;

    public WorkflowDemoClock(Clock base) {
        this(base, new AtomicReference<>(Duration.ZERO));
    }

    private WorkflowDemoClock(Clock base, AtomicReference<Duration> offset) {
        this.base = base;
        this.offset = offset;
    }

    public Instant advance(int days) {
        if (days < 1 || days > 60)
            throw WorkflowDefinition.invalid("days", "Advance 1–60 calendar days");
        offset.updateAndGet(old -> old.plus(Duration.ofDays(days)));
        return instant();
    }

    public Instant instant() {
        return base.instant().plus(offset.get());
    }

    public ZoneId getZone() {
        return base.getZone();
    }

    public Clock withZone(ZoneId zone) {
        return new WorkflowDemoClock(base.withZone(zone), offset);
    }
}
