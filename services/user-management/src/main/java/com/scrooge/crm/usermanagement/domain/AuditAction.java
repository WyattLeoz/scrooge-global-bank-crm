package com.scrooge.crm.usermanagement.domain;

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
    // LOGIN_SUCCEEDED is emitted exactly once, by the session-creation
    // transaction, per the confirmed definition: a user who obtains Cognito
    // tokens but never establishes an authoritative CRM session has
    // authenticated with the identity provider but has not logged into the CRM.
    // Token refresh is not another login, and provider-side revocation or global
    // sign-out does not create a second logout event.
    LOGIN_SUCCEEDED,
    LOGOUT_SUCCEEDED,
    USER_SESSIONS_TERMINATED,

    // Password changes and resets. Passwords and reset codes stay in Cognito and
    // never reach an audit payload.
    PASSWORD_CHANGED,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_COMPLETED,

    // Account updates.
    USER_PROFILE_UPDATED,
    USER_EMAIL_CHANGE_REQUESTED,
    USER_EMAIL_CHANGE_ACTIVATED,

    // Role changes.
    USER_PROMOTION_STARTED,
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
