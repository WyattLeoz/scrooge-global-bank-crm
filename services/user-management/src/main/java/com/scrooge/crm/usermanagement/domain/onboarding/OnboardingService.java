package com.scrooge.crm.usermanagement.domain.onboarding;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;

import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;

import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import org.springframework.beans.factory.annotation.Autowired;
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
 *       anything less leaves them pending and changes nothing. Accounts on the configured exemption
 *       list (evaluation accounts) need no TOTP factor;</li>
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
    private final TotpExemptions exemptions;

    public OnboardingService(
            CrmUserRepository users,
            IdentityProviderPort provider,
            OnboardingActivationService activation,
            AuthorizationCheckService authorizationChecks) {
        this(users, provider, activation, authorizationChecks, TotpExemptions.NONE);
    }

    @Autowired
    public OnboardingService(
            CrmUserRepository users,
            IdentityProviderPort provider,
            OnboardingActivationService activation,
            AuthorizationCheckService authorizationChecks,
            TotpExemptions exemptions) {
        this.users = users;
        this.provider = provider;
        this.activation = activation;
        this.authorizationChecks = authorizationChecks;
        this.exemptions = exemptions;
    }

    /**
     * @throws ActorAuthorizationException if the token is bound to no onboarding user, or a non-pending
     *         caller is refused by the entry check
     * @throws ProblemException {@link Problem#ONBOARDING_INCOMPLETE} if provider setup is not complete
     * @throws ProblemException {@link Problem#IDENTITY_PROVIDER_UNAVAILABLE} if the provider cannot answer
     */
    public CrmUser complete(SessionIdentity token, String requestKey, CorrelationId correlationId) {
        CrmUser user = users.findByCognitoSub(token.subject())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        if (user.status() != AccountStatus.PENDING) {
            return alreadyOnboarded(token, correlationId);
        }

        IdentityProfile profile = provider.findUser(user.id())
                .orElseThrow(() -> new ProblemException(Problem.ONBOARDING_INCOMPLETE, user.id()));
        if (!profile.subject().equals(token.subject())) {
            // The provider profile for this stable ID is not the token's identity.
            throw new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN);
        }
        if (!profile.enabled() || profile.passwordChangeRequired()) {
            throw new ProblemException(Problem.ONBOARDING_INCOMPLETE, user.id());
        }
        // An exempt evaluation account is activated on its permanent password alone.
        boolean totpRequired = !exemptions.exempt(user.email());
        if (totpRequired && !profile.totpActive()) {
            // Managed login can register TOTP without persisting its active preference.
            // Finalize only after checking the linked subject and password, then require
            // a fresh provider read: a successful command alone never activates CRM.
            profile = provider.activateRegisteredTotp(user.id())
                    .orElseThrow(() -> new ProblemException(Problem.ONBOARDING_INCOMPLETE, user.id()));
            if (!profile.subject().equals(token.subject())) {
                throw new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN);
            }
        }
        if (!profile.enabled() || profile.passwordChangeRequired() || (totpRequired && !profile.totpActive())) {
            throw new ProblemException(Problem.ONBOARDING_INCOMPLETE, user.id());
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
                .orElseThrow(() -> new ProblemException(Problem.USER_NOT_FOUND, decision.userId()));
    }
}
