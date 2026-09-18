package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

/**
 * Outcome of evaluating a session against {@link SessionPolicy}.
 *
 * <p>The reasons are distinguished rather than collapsed into a boolean because
 * the audit trail records why access was refused, and because the tests pin each
 * deadline separately.
 */
public enum SessionValidity {

    VALID,

    /** Explicitly ended: logout, or an account-wide termination. */
    TERMINATED,

    /** No qualifying user activity within the inactivity window. */
    EXPIRED_INACTIVITY,

    /** Past the absolute ceiling measured from initial authentication. */
    EXPIRED_ABSOLUTE,

    /** No session row for the identifier presented in the token. */
    UNKNOWN;

    public boolean permitsAccess() {
        return this == VALID;
    }
}
