package com.scrooge.crm.usermanagement.domain.credential;


/** The private reconciliation command cannot safely act on the requested user. */
public class CredentialTransitionReconciliationRefusedException extends RuntimeException {

    public CredentialTransitionReconciliationRefusedException() {
        super("credential transition is not eligible for reconciliation");
    }
}
