package com.scrooge.crm.clientrequest.domain.context;

public class ClientRecordsException extends RuntimeException {

    public enum Reason { NOT_VISIBLE, UNAVAILABLE }

    private final Reason reason;

    public ClientRecordsException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
