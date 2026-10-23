package com.scrooge.crm.usermanagement.domain.credential;


/** Safe classification of a synchronous provider credential operation. */
public enum CredentialOperationOutcome {
    SUCCEEDED,
    PASSWORD_POLICY_REJECTED,
    RESET_CODE_INVALID,
    TRANSIENT_FAILURE,
    REJECTED
}
