package com.scrooge.crm.usermanagement.domain.onboarding;

import com.scrooge.crm.usermanagement.domain.*;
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

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandClaimService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import org.springframework.stereotype.Service;

/**
 * Onboarding completion: the one protected operation a {@code PENDING} user may reach.
 *
 * <p>The current-state entry check is skipped for this route alone, so this service owns every
 * decision it would have made:
 * <ul>
 *   <li>the token's subject must be bound to a CRM user;</li>
 *   <li>a pending user is activated only if the provider profile for their stable ID holds that same
 *       subject, is enabled, no longer requires a password change and has a verified TOTP factor -
 *       anything less leaves them pending and changes nothing;</li>
 *   <li>any other caller - already active, disabled, deleted - goes through
 *       {@link AuthorizationCheckService#check} and gets exactly what an ordinary protected request
 *       would, so the exemption grants nothing beyond completing a pending onboarding.</li>
 * </ul>
 *
 * <p>Deliberately <b>not transactional</b>, like the identity dispatcher: the provider read happens
 * with no transaction open, so a slow or repeated call cannot pin pooled connections that
 * authorisation checks share or hold the user row lock. Activation then runs in
 * {@link OnboardingActivationService}'s own short transaction, which rechecks the status under lock.
 * If the provider cannot answer, the request fails closed.
 */
@Service
public class OnboardingService {

    private final CrmUserRepository users;
    private final IdentityProviderPort provider;
    private final OnboardingActivationService activation;
    private final AuthorizationCheckService authorizationChecks;

    public OnboardingService(
            CrmUserRepository users,
            IdentityProviderPort provider,
            OnboardingActivationService activation,
            AuthorizationCheckService authorizationChecks) {
        this.users = users;
        this.provider = provider;
        this.activation = activation;
        this.authorizationChecks = authorizationChecks;
    }

    /**
     * @throws ActorAuthorizationException if the token is bound to no onboarding user, or a non-pending
     *         caller is refused by the entry check
     * @throws OnboardingIncompleteException if provider setup is not complete
     * @throws IdentityProviderUnavailableException if the provider cannot answer
     */
    public CrmUser complete(SessionIdentity token, String requestKey, CorrelationId correlationId) {
        CrmUser user = users.findByCognitoSub(token.subject())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        if (user.status() != AccountStatus.PENDING) {
            return alreadyOnboarded(token, correlationId);
        }

        IdentityProfile profile = provider.findUser(user.id())
                .orElseThrow(() -> new OnboardingIncompleteException(user.id()));
        if (!profile.subject().equals(token.subject())) {
            // The provider profile for this stable ID is not the token's identity.
            throw new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN);
        }
        if (!profile.enabled() || profile.passwordChangeRequired()) {
            throw new OnboardingIncompleteException(user.id());
        }
        if (!profile.totpActive()) {
            // Managed login can register TOTP without persisting its active preference.
            // Finalize only after checking the linked subject and password, then require
            // a fresh provider read: a successful command alone never activates CRM.
            profile = provider.activateRegisteredTotp(user.id())
                    .orElseThrow(() -> new OnboardingIncompleteException(user.id()));
            if (!profile.subject().equals(token.subject())) {
                throw new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN);
            }
        }
        if (!profile.enabled() || profile.passwordChangeRequired() || !profile.totpActive()) {
            throw new OnboardingIncompleteException(user.id());
        }
        return activation.activate(user.id(), token, requestKey, correlationId)
                .orElseGet(() -> alreadyOnboarded(token, correlationId));
    }

    /** Never counted as activity: completing onboarding again is not a user action on the CRM. */
    private CrmUser alreadyOnboarded(SessionIdentity token, CorrelationId correlationId) {
        AuthorizationDecision decision = authorizationChecks.check(token, SessionActivity.none(), correlationId);
        if (!decision.granted()) {
            throw new ActorAuthorizationException(decision.denialReason());
        }
        return users.findInDirectoryById(decision.userId())
                .orElseThrow(() -> new UserNotFoundException(decision.userId()));
    }
}
