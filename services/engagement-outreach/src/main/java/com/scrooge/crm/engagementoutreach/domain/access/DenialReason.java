package com.scrooge.crm.engagementoutreach.domain.access;

/** Why a caller was refused. Mirrors User Management's denial reasons. */
public enum DenialReason {
    SESSION_UNKNOWN,
    SESSION_TERMINATED,
    SESSION_EXPIRED_INACTIVITY,
    SESSION_EXPIRED_ABSOLUTE,
    SESSION_IDENTITY_MISMATCH,
    ACCOUNT_UNKNOWN,
    ACCOUNT_NOT_ACTIVE,
    CREDENTIAL_TRANSITION_ACTIVE;

    /** Session problems are fixed by signing in again (401); account problems are not (403). */
    public boolean requiresReauthentication() {
        return name().startsWith("SESSION_");
    }
}
