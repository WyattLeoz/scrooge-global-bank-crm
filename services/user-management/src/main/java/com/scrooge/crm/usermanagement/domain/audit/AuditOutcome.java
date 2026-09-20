package com.scrooge.crm.usermanagement.domain.audit;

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
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

/**
 * How an audited operation ended.
 *
 * <p>A closed three-value vocabulary, unlike {@link AuditAction} which grows with
 * each workflow. The database holds it as a CHECK constraint for that reason.
 *
 * <p>There is deliberately no {@code NO_OP} constant: a no-op update produces no
 * audit event at all (Q&amp;A LCC15), so the absence of a record is the
 * representation. A constant here would invite writing one.
 */
public enum AuditOutcome {

    /** The business change was applied and committed. */
    SUCCEEDED,

    /** The operation was refused by an authorisation or lifecycle rule. */
    DENIED,

    /** The operation was attempted and could not be completed. */
    FAILED;

    /** Whether this outcome records a change that actually reached the database. */
    public boolean changedState() {
        return this == SUCCEEDED;
    }
}
