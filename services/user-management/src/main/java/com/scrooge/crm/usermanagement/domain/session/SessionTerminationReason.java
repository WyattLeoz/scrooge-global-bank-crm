package com.scrooge.crm.usermanagement.domain.session;


/**
 * Why a session was ended. Recorded for the audit trail, and to distinguish the
 * one session-scoped case from the account-wide ones.
 *
 * <p>{@link #LOGOUT} and {@link #PAGE_CLOSED} end a single session. Every other
 * value ends every session the user holds, on every device, including the one
 * that initiated the change.
 */
public enum SessionTerminationReason {

    /** Ordinary logout. Terminates this session only; other devices stay signed in. */
    LOGOUT,

    /**
     * The page holding this session went away. Known so a later release may terminate on it and
     * a previous release can still read such a row; nothing writes it yet. Today the close only
     * sets {@code page_hidden_at}, and {@code SESSION_ENDED} carries {@code PAGE_CLOSED} as its
     * reason code.
     */
    PAGE_CLOSED,

    PASSWORD_CHANGED,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_COMPLETED,
    EMAIL_CHANGE_ACTIVATED,
    ACCOUNT_DISABLED,
    ACCOUNT_DELETED,
    MFA_RECOVERED,

    /** Administrative or emergency termination outside the ordinary workflows. */
    ADMINISTRATIVE;

    /** Whether this reason terminates every session the user holds. */
    public boolean isAccountWide() {
        return this != LOGOUT && this != PAGE_CLOSED;
    }
}
