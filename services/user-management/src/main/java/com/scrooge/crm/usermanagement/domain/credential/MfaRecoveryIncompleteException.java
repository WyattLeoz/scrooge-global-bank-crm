package com.scrooge.crm.usermanagement.domain.credential;

/** Safe classifications so recovery guidance never guesses which provider step is missing. */
public class MfaRecoveryIncompleteException extends IllegalStateException {
    public enum Reason {
        INCOMPLETE,
        RESET_PENDING,
        REAUTHENTICATION_REQUIRED,
        AUTHENTICATOR_NOT_VERIFIED
    }

    private final Reason reason;

    public MfaRecoveryIncompleteException() {
        this(Reason.INCOMPLETE);
    }

    public MfaRecoveryIncompleteException(Reason reason) {
        super("Authenticator recovery is not complete");
        this.reason = reason;
    }

    public String code() {
        return "MFA_RECOVERY_" + reason.name();
    }
}
