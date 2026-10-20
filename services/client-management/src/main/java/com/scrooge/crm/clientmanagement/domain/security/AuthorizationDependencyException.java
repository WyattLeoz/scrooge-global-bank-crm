package com.scrooge.crm.clientmanagement.domain.security;

public final class AuthorizationDependencyException extends RuntimeException {

    private final AuthorizationFailureReason reason;

    public AuthorizationDependencyException(AuthorizationFailureReason reason, Throwable cause) {
        super("Current user authorization dependency failed", cause);
        this.reason = reason;
    }

    public AuthorizationFailureReason reason() {
        return reason;
    }
}
