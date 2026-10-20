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
 * The fields whose before/after values may appear in an audit payload.
 *
 * <p><b>This enum is the sanitisation rule.</b> There is deliberately no constant
 * for a password, token, TOTP secret, verification code, reset code or session
 * identifier, so no payload can carry one and there is no sanitising step a
 * developer can forget. Widening what gets recorded means adding a constant here,
 * which makes the widening a reviewable change rather than an accident at a call
 * site.
 *
 * <p>Declaration order is significant: {@link AuditChangeSet} serialises changes in
 * it, which keeps {@link AuditEvent#contentDigest()} stable regardless of the order
 * a caller happened to add them.
 *
 * @see AuditPayload
 */
public enum AuditField {

    FIRST_NAME,
    LAST_NAME,
    EMAIL,
    ROLE,
    ACCOUNT_STATUS,
    ONBOARDING_COMPLETED_AT,

    TERMINATION_REASON,
    TERMINATED_SESSION_COUNT,

    /** Why an operation was refused. Always an {@link AuditDenialReason} name, never free text. */
    DENIAL_REASON,

    REDRIVEN_EVENT_ID,
    EXHAUSTED_ATTEMPT_COUNT,

    /** Historical external helpdesk reference, retained for reading older events. */
    VERIFICATION_REFERENCE,

    /** Server-generated non-secret reference identifying an authenticator recovery. */
    RECOVERY_REFERENCE,

    /** The administrator attested to identity verification; never the evidence itself. */
    IDENTITY_VERIFIED
}
