package com.scrooge.crm.usermanagement.domain.session;

/**
 * Why a session that nobody terminated is over: the {@code SESSION_ENDED} audit reason code.
 *
 * <p>Distinct from {@link SessionTerminationReason}, which says why a session was cut short.
 * These sessions were not cut short; a deadline passed.
 */
public enum SessionEndReason {

    /** The page said it was going away and no request came after; dated at that report. */
    PAGE_CLOSED,

    /** No qualifying activity for the inactivity window; dated at last activity plus the window. */
    INACTIVITY_TIMEOUT,

    /** The absolute lifetime ran out first; dated at authentication plus the lifetime. */
    ABSOLUTE_TIMEOUT
}
