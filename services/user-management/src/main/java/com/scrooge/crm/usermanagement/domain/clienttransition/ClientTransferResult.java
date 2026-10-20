package com.scrooge.crm.usermanagement.domain.clienttransition;

/** The confirmed assignment-block state after a bulk ownership transfer, plus how many clients moved. */
public record ClientTransferResult(ClientTransitionState state, int transferredCount) {

    public ClientTransferResult {
        if (state == null) {
            throw new IllegalArgumentException("state must not be null");
        }
        if (transferredCount < 0) {
            throw new IllegalArgumentException("transferredCount must not be negative");
        }
    }
}
