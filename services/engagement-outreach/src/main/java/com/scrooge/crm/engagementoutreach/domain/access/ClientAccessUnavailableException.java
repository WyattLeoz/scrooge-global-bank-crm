package com.scrooge.crm.engagementoutreach.domain.access;

/** Client Management could not decide: 503, nothing read or written. */
public class ClientAccessUnavailableException extends RuntimeException {

    public ClientAccessUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
