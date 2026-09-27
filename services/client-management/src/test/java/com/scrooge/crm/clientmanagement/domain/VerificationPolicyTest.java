package com.scrooge.crm.clientmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class VerificationPolicyTest {

    private final VerificationPolicy policy = new VerificationPolicy();

    @Test
    void approvalActivatesAnUnverifiedClient() {
        VerificationPolicy.VerificationDecision decision = policy.approve(
            ClientLifecycle.INACTIVE,
            VerificationStatus.UNVERIFIED
        );

        assertThat(decision.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
        assertThat(decision.verificationStatus()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(decision.changed()).isTrue();
    }

    @Test
    void duplicateApprovalIsANoOp() {
        VerificationPolicy.VerificationDecision decision = policy.approve(
            ClientLifecycle.ACTIVE,
            VerificationStatus.APPROVED
        );

        assertThat(decision.changed()).isFalse();
    }

    @Test
    void deletedClientCannotBeApproved() {
        assertThatThrownBy(() -> policy.approve(ClientLifecycle.DELETED, VerificationStatus.UNVERIFIED))
            .isInstanceOf(IllegalStateException.class);
    }
}

