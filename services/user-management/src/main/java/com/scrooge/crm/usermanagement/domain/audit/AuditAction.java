package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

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
 * The audited CRM events this service owns.
 *
 * <p>Covers every event class the brief requires for Feature 1 - registration,
 * login, logout, password changes and resets, account updates, role changes and
 * deactivation - plus the administrator deletion and MFA-recovery operations this
 * service also controls.
 *
 * <p>This vocabulary <b>grows</b>: each workflow from UM-008 onwards adds members.
 * That is why there is no matching database CHECK constraint, unlike
 * {@link AuditOutcome} - a constraint would force one migration per new event type
 * for no safety this enum and {@code VARCHAR(80)} do not already provide.
 *
 * <p>Nothing here names a credential operation performed by the identity provider
 * outside a CRM transaction. Failed authentication attempts are deliberately
 * absent: without Cognito Plus event export there is no trustworthy source for
 * them, and an untrusted browser report must never become an audit record.
 */
public enum AuditAction {

    // Registration and user creation.
    USER_CREATED,
    USER_INVITATION_RESENT,
    USER_ONBOARDING_COMPLETED,

    // Login and logout.
    //
    // Both are one-time session transitions and both take their audit identity from
    // AuditIdempotencyKey.forSession, never from a caller header, so each happens
    // exactly once per session even under concurrent first requests or a repeated
    // logout.
    //
    // LOGIN_SUCCEEDED is emitted by the session-creation transaction, per the
    // confirmed definition: a user who obtains Cognito tokens but never establishes
    // an authoritative CRM session has authenticated with the identity provider but
    // has not logged into the CRM. Token refresh is not another login, and
    // provider-side revocation or global sign-out does not create a second logout
    // event.
    //
    // There is deliberately no action for account-wide session termination.
    // Terminating every session is a *consequence* of an owning action - disable,
    // delete, password change, completed reset, activated email change, MFA recovery -
    // and each of those is audited in its own right. A separate event would mean two
    // audit records for one operation. The number of sessions ended rides on the
    // owning event as AuditField.TERMINATED_SESSION_COUNT instead.
    LOGIN_SUCCEEDED,
    LOGOUT_SUCCEEDED,

    // Password changes and resets. Passwords and reset codes stay in Cognito and
    // never reach an audit payload.
    PASSWORD_CHANGED,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_COMPLETED,
    CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED,

    // Account updates.
    USER_PROFILE_UPDATED,
    USER_EMAIL_CHANGE_REQUESTED,
    USER_EMAIL_CHANGE_ACTIVATED,

    // Role changes.
    USER_PROMOTION_STARTED,
    USER_PROMOTION_CLIENTS_TRANSFERRED,
    USER_PROMOTION_CANCELLED,
    USER_ROLE_CHANGED,

    // Deactivation and administrator deletion.
    USER_DISABLED,
    USER_ENABLED,
    USER_DELETED,

    // MFA recovery, a User Management controlled endpoint rather than a direct
    // provider self-service flow.
    MFA_RECOVERY_STARTED,
    MFA_RECOVERY_COMPLETED,

    /**
     * Redriving a failed delivery is itself an administrative act, so it is
     * audited. The redriven event keeps its own identifier; this records who
     * asked for the redelivery.
     */
    AUDIT_EVENT_REDRIVEN
}
