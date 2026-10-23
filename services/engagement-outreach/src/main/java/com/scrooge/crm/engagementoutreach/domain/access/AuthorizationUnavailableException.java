package com.scrooge.crm.engagementoutreach.domain.access;

/** The authorization source could not answer. Callers must treat this as "not granted" (503). */
public class AuthorizationUnavailableException extends RuntimeException {

    public AuthorizationUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
