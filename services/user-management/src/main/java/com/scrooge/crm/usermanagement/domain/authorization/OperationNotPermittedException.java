package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.*;

/** The actor's current role does not permit the operation on this target. */
public class OperationNotPermittedException extends RuntimeException {

    private final UserOperation operation;

    public OperationNotPermittedException(UserOperation operation) {
        super("operation not permitted: " + operation);
        this.operation = operation;
    }

    public UserOperation operation() {
        return operation;
    }
}
