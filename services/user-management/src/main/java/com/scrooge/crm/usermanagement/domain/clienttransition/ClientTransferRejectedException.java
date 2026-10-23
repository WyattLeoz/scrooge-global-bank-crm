package com.scrooge.crm.usermanagement.domain.clienttransition;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;

/**
 * An explicit CM conflict guarantees that this serialized attempt made no ownership changes.
 * The caller sees the same problem as any other handover failure.
 */
public class ClientTransferRejectedException extends ProblemException {
    public ClientTransferRejectedException() {
        super(Problem.CLIENT_TRANSITION_UNAVAILABLE, "transfer rejected");
    }
}
