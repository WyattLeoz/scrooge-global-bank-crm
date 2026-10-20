package com.scrooge.crm.clientmanagement.domain.security;

public enum AuthorizationDenialReason {
    SESSION_UNKNOWN,
    SESSION_TERMINATED,
    SESSION_EXPIRED_INACTIVITY,
    SESSION_EXPIRED_ABSOLUTE,
    SESSION_IDENTITY_MISMATCH,
    ACCOUNT_UNKNOWN,
    ACCOUNT_NOT_ACTIVE,
    CREDENTIAL_TRANSITION_ACTIVE;

    public boolean requiresReauthentication() {
        return name().startsWith("SESSION_");
    }
}
