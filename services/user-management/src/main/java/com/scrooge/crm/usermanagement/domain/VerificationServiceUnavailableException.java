package com.scrooge.crm.usermanagement.domain;

/** Verification cannot proceed without the configured secret; never expose provider error text. */
public class VerificationServiceUnavailableException extends RuntimeException {
    public VerificationServiceUnavailableException() {
        super("VERIFICATION_SECRET_UNAVAILABLE");
    }

    public VerificationServiceUnavailableException(Throwable cause) {
        super("VERIFICATION_SECRET_UNAVAILABLE", cause);
    }
}
