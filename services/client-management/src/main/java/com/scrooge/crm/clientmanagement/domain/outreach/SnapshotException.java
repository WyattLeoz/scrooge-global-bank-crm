package com.scrooge.crm.clientmanagement.domain.outreach;

/** Fixed messages deliberately do not include source fields, tokens or SQL. */
public final class SnapshotException extends RuntimeException {
    public enum Kind { INVALID_REQUEST, NOT_FOUND, EXPIRED, INVALID_SOURCE }
    private final Kind kind;
    public SnapshotException(Kind kind) {
        super(switch (kind) {
            case INVALID_REQUEST -> "Invalid snapshot request";
            case NOT_FOUND -> "Snapshot not found";
            case EXPIRED -> "Snapshot expired; start a new run with a new key";
            case INVALID_SOURCE -> "Snapshot capture is temporarily unavailable";
        });
        this.kind = kind;
    }
    public Kind kind() { return kind; }
}
