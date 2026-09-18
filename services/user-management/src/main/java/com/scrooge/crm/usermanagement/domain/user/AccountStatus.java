package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * Lifecycle state of a CRM user account.
 *
 * <p>{@link #DISABLED} and {@link #DELETED} are deliberately distinct. A disabled
 * account can be re-enabled with the same identity and audit history; a deleted
 * account cannot be restored, re-enabled, or re-created against the same identity.
 * Deletion is soft: the row, its stable ID, its audit attribution and its email
 * reservation all survive.
 */
public enum AccountStatus {

    /** Invited but not yet through password setup and verified TOTP enrolment. */
    PENDING,

    ACTIVE,

    DISABLED,

    /** Soft-deleted. Terminal: never returns to any other status. */
    DELETED;

    /**
     * Whether an account in this state may hold protected CRM access.
     *
     * <p>Only ACTIVE qualifies. PENDING has not completed onboarding, and the
     * other two have had access withdrawn.
     */
    public boolean permitsProtectedAccess() {
        return this == ACTIVE;
    }

    public boolean isTerminal() {
        return this == DELETED;
    }
}
