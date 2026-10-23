package com.scrooge.crm.engagementoutreach.domain.snapshot;

/** Bounded diagnostic codes only: do not put source facts, URLs or credentials in exceptions. */
public final class SnapshotFault extends RuntimeException {
    public enum Kind { UNAVAILABLE, AUTHORIZATION, EXPIRED, STALE, INVALID, LOCAL_STATE }
    private final Kind kind;
    public SnapshotFault(Kind kind) { super("Snapshot synchronization: " + kind.name()); this.kind = kind; }
    public Kind kind() { return kind; }
}
