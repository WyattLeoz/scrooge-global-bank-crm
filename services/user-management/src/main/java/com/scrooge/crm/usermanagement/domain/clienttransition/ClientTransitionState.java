package com.scrooge.crm.usermanagement.domain.clienttransition;

/** Minimal Client Service response for a promotion handover; it deliberately contains no client data. */
public record ClientTransitionState(boolean blockActive, int remainingAssignmentCount) {

    public ClientTransitionState {
        if (remainingAssignmentCount < 0) {
            throw new IllegalArgumentException("remainingAssignmentCount must not be negative");
        }
    }

    public boolean readyForPromotion() {
        return blockActive && remainingAssignmentCount == 0;
    }
}
