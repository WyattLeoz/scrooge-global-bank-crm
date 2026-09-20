package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * The identity-provider changes User Management makes after its own local commit.
 *
 * <p>A growing vocabulary, so {@code identity_command_outbox.command_type} carries no check
 * constraint: activating a verified email change (UM-016) and removing a lost TOTP factor
 * (UM-018) add members once their inputs exist. Password changes and resets are deliberately
 * absent - they carry a password or confirmation code, which must never be stored, so they run
 * synchronously instead of through this outbox.
 */
public enum IdentityCommandType {

    /** Provision the provider profile for a newly invited user and deliver its invitation. */
    CREATE_USER,

    /** Replace a pending user's temporary credential and send the invitation again. */
    RESEND_INVITATION,

    /** Block provider sign-in, for a disabled or deleted CRM user. */
    DISABLE_USER,

    /** Allow provider sign-in again, only for a CRM user who is currently active. */
    ENABLE_USER,

    /** Makes a verified email-change request the provider login alias. */
    ACTIVATE_EMAIL,

    /** Revoke the user's provider refresh tokens, as defence in depth after account-wide termination. */
    GLOBAL_SIGN_OUT,

    /** Cognito sends a reset code; no password or code is stored in this outbox. */
    RESET_PASSWORD,

    /** Removes a lost Cognito software-token MFA factor before replacement enrollment. */
    RESET_MFA
}
