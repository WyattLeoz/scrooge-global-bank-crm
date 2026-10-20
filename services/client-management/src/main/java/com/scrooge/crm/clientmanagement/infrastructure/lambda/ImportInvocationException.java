package com.scrooge.crm.clientmanagement.infrastructure.lambda;

/**
 * Signals that one import invocation ended in a terminal {@code FAILED} run. The exception carries
 * only the run identifier and the terminal status so the EventBridge Scheduler retry policy and the
 * dead-letter queue can observe the failure; it never carries a token, secret, amount, payload, or
 * the opaque source cursor.
 */
public class ImportInvocationException extends RuntimeException {

    public ImportInvocationException(String message) {
        super(message);
    }
}
