package com.scrooge.crm.meetingcopilot.domain.access;

/**
 * A CRM service could not give a trustworthy answer (down, timed out, or
 * answered something unexpected). For the access check this must fail closed:
 * "could not verify" is never treated as "assigned".
 */
public class CrmUnavailableException extends RuntimeException {

    public CrmUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public CrmUnavailableException(String message) {
        super(message);
    }
}
