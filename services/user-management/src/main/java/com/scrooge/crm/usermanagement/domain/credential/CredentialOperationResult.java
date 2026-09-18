package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import java.util.Objects;

/**
 * A provider answer which deliberately contains neither a provider message nor
 * credential material.  Callers may safely map {@link #code()} to a fixed API
 * problem code or an operational metric.
 */
public record CredentialOperationResult(CredentialOperationOutcome outcome, String code) {

    public CredentialOperationResult {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome == CredentialOperationOutcome.SUCCEEDED) {
            if (code != null) {
                throw new IllegalArgumentException("a successful credential operation has no diagnostic code");
            }
        } else if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("a failed credential operation needs a diagnostic code");
        }
    }

    public static CredentialOperationResult succeeded() {
        return new CredentialOperationResult(CredentialOperationOutcome.SUCCEEDED, null);
    }

    public static CredentialOperationResult passwordPolicyRejected() {
        return new CredentialOperationResult(CredentialOperationOutcome.PASSWORD_POLICY_REJECTED,
                "PASSWORD_POLICY_REJECTED");
    }

    public static CredentialOperationResult resetCodeInvalid() {
        return new CredentialOperationResult(CredentialOperationOutcome.RESET_CODE_INVALID, "RESET_CODE_INVALID");
    }

    public static CredentialOperationResult transientFailure(String code) {
        return new CredentialOperationResult(CredentialOperationOutcome.TRANSIENT_FAILURE, code);
    }

    public static CredentialOperationResult rejected(String code) {
        return new CredentialOperationResult(CredentialOperationOutcome.REJECTED, code);
    }
}
