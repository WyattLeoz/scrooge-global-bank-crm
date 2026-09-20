package com.scrooge.crm.usermanagement.domain.clienttransition;

/** A fail-closed Client Service dependency failure; callers must retain the Agent role. */
public class ClientTransitionUnavailableException extends RuntimeException {

    public ClientTransitionUnavailableException(String code) {
        super(code);
    }
}
