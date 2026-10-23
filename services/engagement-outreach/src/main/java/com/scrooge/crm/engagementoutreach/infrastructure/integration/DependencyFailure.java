package com.scrooge.crm.engagementoutreach.infrastructure.integration;

/**
 * Inside an adapter: the other service could not give an answer (timeout, connection error, 5xx,
 * unreadable body, token failure). The circuit breaker counts only these; a clear "no" is a
 * successful call. Adapters translate it to their port's exception before it leaves.
 */
public class DependencyFailure extends RuntimeException {

    public DependencyFailure(String message, Throwable cause) {
        super(message, cause);
    }

    public DependencyFailure(String message) {
        super(message);
    }
}
