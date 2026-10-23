package com.scrooge.crm.usermanagement.domain;

/**
 * Every refusal the domain reports to a caller, with the wording the caller receives.
 *
 * <p>{@code type} and {@code code} are a published contract: the frontend and other services key
 * on them, so changing one is a breaking API change. No detail names a user, an email, a state or a
 * provider message - responses must not enable account enumeration, and the specific reason stays in
 * the log, found by correlation ID.
 */
public enum Problem {

    PASSWORD_POLICY_REJECTED(Kind.INVALID, "validation-failed", "Invalid password", "PASSWORD_POLICY_REJECTED",
            "The password does not meet the required policy."),

    /** A high-impact root action requires a session authenticated within five minutes. */
    REAUTHENTICATION_REQUIRED(Kind.REAUTHENTICATION_REQUIRED, "session-invalid", "Reauthentication required",
            "REAUTHENTICATION_REQUIRED", "Authenticate again before performing this operation."),

    /**
     * The actor's current role does not permit the operation on this target, or a machine caller
     * asked for another service's audit view. Neither the operation nor the target is named, so a
     * refusal cannot be used to map what a caller may not do, or to whom.
     */
    FORBIDDEN(Kind.FORBIDDEN, "forbidden", "Forbidden", "FORBIDDEN",
            "The caller is not permitted to perform this operation."),

    /**
     * An unknown user - and, on a normal read, a deleted one. Both produce this same problem, so a
     * read never reveals that a deleted row exists.
     */
    USER_NOT_FOUND(Kind.NOT_FOUND, "user-not-found", "User not found", "USER_NOT_FOUND", "The user was not found."),
    AUDIT_EVENT_NOT_FOUND(Kind.NOT_FOUND, "audit-event-not-found", "Audit event not found", "AUDIT_EVENT_NOT_FOUND",
            "The audit event was not found."),

    /**
     * A mutation on a soft-deleted user, which is never modified, restored or re-enabled. Raised only
     * after the actor's permission to manage the target was confirmed.
     */
    USER_DELETED(Kind.CONFLICT, "user-deleted", "User deleted", "USER_DELETED", "The user has been deleted."),

    /**
     * The login email is already reserved, by any user in any status. Raised only after the actor was
     * confirmed as an administrator allowed to create this role, so creation cannot probe addresses.
     */
    EMAIL_UNAVAILABLE(Kind.CONFLICT, "email-unavailable", "Email unavailable", "EMAIL_UNAVAILABLE",
            "The email address cannot be assigned to a new user."),

    /**
     * Disabling a user who is not active, or enabling one who is not disabled. Raised only after the
     * actor was confirmed to manage the target, and the status itself is still not named.
     */
    USER_STATUS_CONFLICT(Kind.CONFLICT, "user-status-conflict", "User status conflict", "USER_STATUS_CONFLICT",
            "The user's current status does not allow this operation."),

    /** An invitation can only be resent while its user is still pending onboarding. */
    USER_NOT_PENDING(Kind.CONFLICT, "user-not-pending", "User not pending", "USER_NOT_PENDING",
            "The user has no pending invitation."),

    /**
     * The identity provider does not yet show both a permanent password and a verified TOTP factor,
     * or holds no enabled profile. The CRM user stays pending; nothing is changed.
     */
    ONBOARDING_INCOMPLETE(Kind.CONFLICT, "onboarding-incomplete", "Onboarding incomplete", "ONBOARDING_INCOMPLETE",
            "Password setup and authenticator enrolment are not both complete."),

    /** Public reset failures must not reveal code, expiry, or account state. */
    RESET_CODE_INVALID(Kind.CONFLICT, "conflicting-state", "Reset could not be completed", "RESET_CODE_INVALID",
            "The reset code could not be accepted."),

    // Email-change verification outcomes. Each one's state change commits before the 409 returns.
    VERIFICATION_EXPIRED(Kind.CONFLICT, "conflicting-state", "Conflicting state", "VERIFICATION_EXPIRED",
            "The verification could not be accepted."),
    VERIFICATION_CODE_INVALID(Kind.CONFLICT, "conflicting-state", "Conflicting state", "VERIFICATION_CODE_INVALID",
            "The verification could not be accepted."),
    VERIFICATION_ATTEMPTS_EXHAUSTED(Kind.CONFLICT, "conflicting-state", "Conflicting state",
            "VERIFICATION_ATTEMPTS_EXHAUSTED", "The verification could not be accepted."),

    // Authenticator recovery outcomes: fixed classifications, so guidance never guesses which
    // provider step is missing.
    MFA_RECOVERY_INCOMPLETE(Kind.CONFLICT, "mfa-recovery-incomplete", "Recovery could not be confirmed",
            "MFA_RECOVERY_INCOMPLETE", Details.MFA_RECOVERY),
    MFA_RECOVERY_RESET_PENDING(Kind.CONFLICT, "mfa-recovery-incomplete", "Recovery could not be confirmed",
            "MFA_RECOVERY_RESET_PENDING", Details.MFA_RECOVERY),
    MFA_RECOVERY_REAUTHENTICATION_REQUIRED(Kind.CONFLICT, "mfa-recovery-incomplete", "Recovery could not be confirmed",
            "MFA_RECOVERY_REAUTHENTICATION_REQUIRED", Details.MFA_RECOVERY),
    MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED(Kind.CONFLICT, "mfa-recovery-incomplete", "Recovery could not be confirmed",
            "MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED", Details.MFA_RECOVERY),

    /** A promotion must not advance against conflicting handover state. */
    PROMOTION_CONFLICT(Kind.CONFLICT, "conflicting-state", "Handover cannot proceed", "PROMOTION_CONFLICT",
            "Refresh the promotion status. Handover must be ready before completion, and completion cannot race cancellation."),

    /** The receiving Agent is decided here, where the directory lives, not after the handover call. */
    INELIGIBLE_TRANSFER_TARGET(Kind.CONFLICT, "ineligible-transfer-target", "Receiving Agent not eligible",
            "INELIGIBLE_TRANSFER_TARGET", "Choose a different Agent who is active and not the account being promoted."),

    /** A different immutable event already owns the supplied event ID. */
    AUDIT_EVENT_CONFLICT(Kind.CONFLICT, "audit-event-conflict", "Audit event conflict", "AUDIT_EVENT_CONFLICT",
            "A different audit event already uses this event identifier."),

    /** The canonical store could not durably decide an ingestion attempt. */
    AUDIT_INGESTION_UNAVAILABLE(Kind.UNAVAILABLE, "audit-store-unavailable", "Audit store unavailable",
            "AUDIT_STORE_UNAVAILABLE", "The audit event could not be durably accepted."),

    /** A final audit-store read failed; callers should retry rather than treat it as a domain conflict. */
    AUDIT_READ_UNAVAILABLE(Kind.UNAVAILABLE, "audit-store-unavailable", "Audit store unavailable",
            "AUDIT_STORE_UNAVAILABLE", "Audit history is temporarily unavailable. Please try again."),

    /** A fail-closed Client Service dependency failure; callers must retain the Agent role. */
    CLIENT_TRANSITION_UNAVAILABLE(Kind.UNAVAILABLE, "client-transition-unavailable", "Handover service unavailable",
            "CLIENT_TRANSITION_UNAVAILABLE",
            "The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available."),

    /** Verification cannot proceed without the configured secret. */
    VERIFICATION_SERVICE_UNAVAILABLE(Kind.UNAVAILABLE, "verification-service-unavailable",
            "Email verification unavailable", "VERIFICATION_SERVICE_UNAVAILABLE",
            "Email verification is unavailable. Contact your administrator to check the verification service before retrying."),

    /**
     * A synchronous identity-provider read could not be answered. Callers fail closed: onboarding
     * stays pending rather than completing on an unverified provider state.
     */
    IDENTITY_PROVIDER_UNAVAILABLE(Kind.UNAVAILABLE, "identity-provider-unavailable", "Identity provider unavailable",
            "IDENTITY_PROVIDER_UNAVAILABLE", "The request could not be verified. Try again.");

    /** What kind of refusal this is; the API turns it into a status code. */
    public enum Kind {
        /** The request was well-formed but carried a value the domain rejects. */
        INVALID,
        /** The caller must authenticate again before retrying. */
        REAUTHENTICATION_REQUIRED,
        FORBIDDEN,
        NOT_FOUND,
        /** The request was well-formed; the current state disallowed it. */
        CONFLICT,
        /** A dependency could not answer; the caller may retry. */
        UNAVAILABLE
    }

    private static final class Details {
        static final String MFA_RECOVERY =
                "Recovery could not yet be confirmed. Follow the recovery screen for the next step.";
    }

    private final Kind kind;
    private final String type;
    private final String title;
    private final String code;
    private final String detail;

    Problem(Kind kind, String type, String title, String code, String detail) {
        this.kind = kind;
        this.type = type;
        this.title = title;
        this.code = code;
        this.detail = detail;
    }

    public Kind kind() {
        return kind;
    }

    /** The problem type's name, the last segment of its {@code urn:crm:problem:} URI. */
    public String type() {
        return type;
    }

    public String title() {
        return title;
    }

    /** The stable machine-readable code clients branch on. */
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
