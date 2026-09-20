package com.scrooge.crm.usermanagement.domain;

/** Supplies the in-memory secret used to derive and verify email-change codes. */
@FunctionalInterface
public interface VerificationSecretPort {

    /**
     * Returns secret material for the current process. Implementations must not persist, log or
     * expose it beyond this boundary.
     */
    byte[] verificationSecret();
}
