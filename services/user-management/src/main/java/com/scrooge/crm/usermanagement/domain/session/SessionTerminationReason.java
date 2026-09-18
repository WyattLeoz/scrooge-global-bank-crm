package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;

/**
 * Why a session was ended. Recorded for the audit trail, and to distinguish the
 * one session-scoped case from the account-wide ones.
 *
 * <p>{@link #LOGOUT} is the only reason that ends a single session. Every other
 * value ends every session the user holds, on every device, including the one
 * that initiated the change.
 */
public enum SessionTerminationReason {

    /** Ordinary logout. Terminates this session only; other devices stay signed in. */
    LOGOUT,

    PASSWORD_CHANGED,
    PASSWORD_RESET_COMPLETED,
    EMAIL_CHANGE_ACTIVATED,
    ACCOUNT_DISABLED,
    ACCOUNT_DELETED,
    MFA_RECOVERED,

    /** Administrative or emergency termination outside the ordinary workflows. */
    ADMINISTRATIVE;

    /** Whether this reason terminates every session the user holds. */
    public boolean isAccountWide() {
        return this != LOGOUT;
    }
}
