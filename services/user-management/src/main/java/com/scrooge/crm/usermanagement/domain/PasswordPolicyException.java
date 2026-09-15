package com.scrooge.crm.usermanagement.domain;

/** Cognito refused a supplied password on policy grounds; no secret is retained. */
public final class PasswordPolicyException extends RuntimeException {
    public PasswordPolicyException() {
        super("PASSWORD_POLICY_REJECTED");
    }
}
