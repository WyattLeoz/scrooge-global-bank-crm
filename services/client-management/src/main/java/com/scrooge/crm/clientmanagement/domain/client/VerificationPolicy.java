package com.scrooge.crm.clientmanagement.domain.client;

public final class VerificationPolicy {

    public VerificationDecision approve(ClientLifecycle lifecycle, VerificationStatus status) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("a deleted client cannot be verified");
        }
        if (status == VerificationStatus.APPROVED) {
            return new VerificationDecision(lifecycle, status, false);
        }
        return new VerificationDecision(ClientLifecycle.ACTIVE, VerificationStatus.APPROVED, true);
    }

    public record VerificationDecision(
        ClientLifecycle lifecycle,
        VerificationStatus verificationStatus,
        boolean changed
    ) {
    }
}

