package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;

import java.util.Optional;
import java.util.UUID;

/**
 * The identity provider, as User Management needs it: provision, re-invite, block, unblock and
 * sign out a CRM user, and read back the profile state onboarding depends on.
 *
 * <p>Provider-neutral. Keycloak is a permitted alternative to Cognito, so no provider type appears
 * here, and every profile is addressed by the stable CRM user ID, which the adapter uses as the
 * provider's internal username.
 *
 * <p>Every command method <b>reports failure by return value, never by exception</b>, so the
 * dispatcher can tell a retryable outage from a terminal answer without parsing provider errors.
 * Every command must be safe to repeat: a replay after an uncertain outcome converges on the
 * profile the first attempt created or changed, and never creates a second one.
 *
 * <p>Nothing here accepts or returns a password, temporary password, confirmation code, token or
 * TOTP secret. The provider generates and delivers the temporary credential itself.
 */
public interface IdentityProviderPort {

    /** Provisions the profile and has the provider deliver the invitation. Succeeds with the profile's subject. */
    IdentityCommandResult createUser(UUID userId, String email);

    /**
     * Replaces the pending user's temporary credential and restarts its validity period. Delivered
     * to the address the provider profile already holds, so no email is passed.
     */
    IdentityCommandResult resendInvitation(UUID userId);

    IdentityCommandResult disableUser(UUID userId);

    IdentityCommandResult enableUser(UUID userId);

    /** Changes the provider login alias after CRM has verified possession of the new address. */
    IdentityCommandResult activateEmail(UUID userId, String email);

    /** Revokes the user's provider refresh tokens. Defence in depth: CRM sessions are the authority. */
    IdentityCommandResult signOutEverywhere(UUID userId);

    /**
     * Replaces a password in the request path. The password is never retained
     * after this call returns and therefore cannot be an identity-outbox command.
     */
    CredentialOperationResult setPermanentPassword(UUID userId, String newPassword);

    /** Ask Cognito to deliver its own one-hour reset code to the verified address. */
    CredentialOperationResult requestPasswordReset(UUID userId);

    /** Administrator reset initiation, safe to repeat through the identity-command outbox. */
    default IdentityCommandResult adminResetPassword(UUID userId) {
        throw new UnsupportedOperationException("administrator password reset is not configured");
    }

    /** Removes a lost software-token MFA factor through the durable identity-command outbox. */
    default IdentityCommandResult deleteSoftwareToken(UUID userId) {
        throw new UnsupportedOperationException("software-token MFA recovery is not configured");
    }

    /** Redeems Cognito's reset code without retaining either code or password. */
    default CredentialOperationResult confirmPasswordReset(UUID userId, String code, String newPassword) {
        throw new UnsupportedOperationException("password-reset completion is not configured");
    }

    /**
     * A synchronous read of the profile, for onboarding completion.
     *
     * @return empty when the provider holds no profile for this user
     * @throws ProblemException {@link Problem#IDENTITY_PROVIDER_UNAVAILABLE} when the provider cannot answer
     */
    Optional<IdentityProfile> findUser(UUID userId);

    /**
     * Activates an already registered authenticator, then reads back provider state.
     * Never registers a factor or replaces a secret. Providers without a separate
     * activation step retain their existing read-only onboarding behavior.
     */
    default Optional<IdentityProfile> activateRegisteredTotp(UUID userId) {
        return findUser(userId);
    }
}
