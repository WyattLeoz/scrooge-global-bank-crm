package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class CredentialOperationResultTest {

    @Test
    void representsASecretFreePasswordPolicyRejection() {
        CredentialOperationResult result = CredentialOperationResult.passwordPolicyRejected();

        assertThat(result.outcome()).isEqualTo(CredentialOperationOutcome.PASSWORD_POLICY_REJECTED);
        assertThat(result.code()).isEqualTo("PASSWORD_POLICY_REJECTED");
    }

    @Test
    void refusesAnEmptyDiagnosticCodeForFailures() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> new CredentialOperationResult(CredentialOperationOutcome.TRANSIENT_FAILURE, " "));
    }
}
