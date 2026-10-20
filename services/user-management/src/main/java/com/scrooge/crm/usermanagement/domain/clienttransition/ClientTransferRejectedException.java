package com.scrooge.crm.usermanagement.domain.clienttransition;

/** An explicit CM conflict guarantees that this serialized attempt made no ownership changes. */
public class ClientTransferRejectedException extends ClientTransitionUnavailableException {
    public ClientTransferRejectedException() { super("CLIENT_TRANSITION_UNAVAILABLE"); }
}
