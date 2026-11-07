package com.scrooge.crm.usermanagement.domain.authorization;

/**
 * Where one authorization check spent its time, for the slow-check log line. One instance per
 * request, filled on the request's own thread, so it needs no synchronization.
 *
 * <p>Holds durations and the path taken only: never a subject, token or user id.
 */
public final class AuthorizationCheckTrace {

    /** The request attribute the controller leaves this under, for the slow-check log filter. */
    public static final String REQUEST_ATTRIBUTE = AuthorizationCheckTrace.class.getName();

    /** Which way the check went. */
    public enum Path {
        /** The session already existed: the cheap path. */
        EXISTING,
        /** This check created the session under the user-row lock. */
        ESTABLISHED,
        /** A concurrent first request created the session while this one waited for the lock. */
        JOINED,
        /** No session was created: unknown or inactive account, or a refused sign-in. */
        REFUSED
    }

    private Path path = Path.EXISTING;
    private long firstReadNanos;
    private long lockWaitNanos;
    private long establishNanos;
    private long bodyNanos;
    private long callNanos;

    void firstRead(long nanos) {
        firstReadNanos = nanos;
    }

    void lockWait(long nanos) {
        lockWaitNanos = nanos;
    }

    void establish(long nanos) {
        establishNanos = nanos;
    }

    void body(long nanos) {
        bodyNanos = nanos;
    }

    void path(Path taken) {
        path = taken;
    }

    public Path path() {
        return path;
    }

    /** The first session lookup, before any establishment. */
    public long firstReadNanos() {
        return firstReadNanos;
    }

    /** Taking the user-row lock, including any wait behind another first request for the same user. */
    public long lockWaitNanos() {
        return lockWaitNanos;
    }

    /** Creating the session and its login record, after the lock was held. */
    public long establishNanos() {
        return establishNanos;
    }

    /** The whole check inside its transaction: excludes taking a pooled connection and the commit. */
    public long bodyNanos() {
        return bodyNanos;
    }

    /**
     * Recorded by the caller around the transactional call: the body plus taking a pooled
     * connection, beginning the transaction and committing it.
     */
    public void call(long nanos) {
        callNanos = nanos;
    }

    public long callNanos() {
        return callNanos;
    }
}
