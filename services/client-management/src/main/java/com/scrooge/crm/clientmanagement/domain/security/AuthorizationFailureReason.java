package com.scrooge.crm.clientmanagement.domain.security;

public enum AuthorizationFailureReason {
    ROLE_NOT_AGENT,
    ACCOUNT_NOT_ACTIVE,
    ENTITY_MISMATCH,
    DEPENDENCY_TIMEOUT,
    DEPENDENCY_UNAVAILABLE,
    INVALID_RESPONSE
}
