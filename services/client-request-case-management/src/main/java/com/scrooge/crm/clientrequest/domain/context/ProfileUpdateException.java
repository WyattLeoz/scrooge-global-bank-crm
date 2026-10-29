package com.scrooge.crm.clientrequest.domain.context;

public class ProfileUpdateException extends RuntimeException {

    /**
     * NOT_VISIBLE: this agent may not change the client. CONFLICT: the profile changed meanwhile, or the new contact
     * details belong to another client. REJECTED: Client Management refused the new values. UNAVAILABLE: no answer.
     */
    public enum Reason { NOT_VISIBLE, CONFLICT, REJECTED, UNAVAILABLE }

    private final Reason reason;

    public ProfileUpdateException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
