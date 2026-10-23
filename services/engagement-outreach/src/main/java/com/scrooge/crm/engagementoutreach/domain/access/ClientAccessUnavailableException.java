package com.scrooge.crm.engagementoutreach.domain.access;

/** Client Management could not decide a write: 503, nothing written (spec §23.2). */
public class ClientAccessUnavailableException extends RuntimeException {

    public ClientAccessUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
