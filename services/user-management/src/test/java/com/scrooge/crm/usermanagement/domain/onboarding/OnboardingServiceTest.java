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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A pending user is activated only when the provider shows both a permanent password and a verified
 * TOTP factor for this very subject; every other caller gets exactly what the ordinary entry check
 * allows.
 *
 * <p><b>The provider is {@link InMemoryIdentityProvider}</b> - evidence about this decision logic, not
 * about Cognito. The repository, activation and entry check are Mockito mocks.
 */
class OnboardingServiceTest {

    @Test
    void completesRegisteredTotpActivationBeforeActivatingCrm() {
        CrmUser user = pending("sub-finalize");
        var remote = mock(IdentityProviderPort.class);
        when(remote.findUser(user.id())).thenReturn(Optional.of(
                new IdentityProfile("sub-finalize", true, false, false)));
        when(remote.activateRegisteredTotp(user.id())).thenReturn(Optional.of(
                new IdentityProfile("sub-finalize", true, false, true)));
        when(activation.activate(user.id(), token("sub-finalize"), KEY, CORRELATION)).thenReturn(Optional.of(user));

        assertThat(new OnboardingService(users, remote, activation, checks)
                .complete(token("sub-finalize"), KEY, CORRELATION)).isSameAs(user);
        verify(remote).activateRegisteredTotp(user.id());
    }

    @Test
    void activationCommandWithoutFreshActiveFactorEvidenceDoesNotActivateCrm() {
        CrmUser user = pending("sub-finalize");
        var remote = mock(IdentityProviderPort.class);
        var incomplete = new IdentityProfile("sub-finalize", true, false, false);
        when(remote.findUser(user.id())).thenReturn(Optional.of(incomplete));
        when(remote.activateRegisteredTotp(user.id())).thenReturn(Optional.of(incomplete));

        assertThatThrownBy(() -> new OnboardingService(users, remote, activation, checks)
                .complete(token("sub-finalize"), KEY, CORRELATION)).isInstanceOf(OnboardingIncompleteException.class);
        verifyNoInteractions(activation);
    }

    @Test
    void finalizationDoesNotRunForIncompletePasswordsAndRechecksTheReturnedSubject() {
        CrmUser user = pending("sub-finalize");
        var remote = mock(IdentityProviderPort.class);
        var service = new OnboardingService(users, remote, activation, checks);
        when(remote.findUser(user.id())).thenReturn(Optional.of(
                new IdentityProfile("sub-finalize", true, true, false)));
        assertThatThrownBy(() -> service.complete(token("sub-finalize"), KEY, CORRELATION))
                .isInstanceOf(OnboardingIncompleteException.class);
        org.mockito.Mockito.verify(remote, org.mockito.Mockito.never()).activateRegisteredTotp(user.id());

        when(remote.findUser(user.id())).thenReturn(Optional.of(
                new IdentityProfile("sub-finalize", true, false, false)));
        when(remote.activateRegisteredTotp(user.id())).thenReturn(Optional.of(
                new IdentityProfile("different-subject", true, false, true)));
        assertThatThrownBy(() -> service.complete(token("sub-finalize"), KEY, CORRELATION))
                .isInstanceOf(ActorAuthorizationException.class);
        verifyNoInteractions(activation);
    }

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");
    private static final String KEY = "request-key-1";

    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final InMemoryIdentityProvider provider = new InMemoryIdentityProvider();
    private final OnboardingActivationService activation = mock(OnboardingActivationService.class);
    private final AuthorizationCheckService checks = mock(AuthorizationCheckService.class);
    private final OnboardingService onboarding = new OnboardingService(users, provider, activation, checks);

    /** A pending user found by their bound subject. */
    private CrmUser pending(String subject) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW.minus(Duration.ofDays(1)));
        user.bindIdentitySubject(subject, NOW.minus(Duration.ofHours(1)));
        when(users.findByCognitoSub(subject)).thenReturn(Optional.of(user));
        return user;
    }

    private static SessionIdentity token(String subject) {
        return new SessionIdentity(subject, "family-" + subject, NOW.minusSeconds(60));
    }

    @Test
    void aPendingUserWhoFinishedPasswordAndTotpSetupIsActivated() {
        CrmUser user = pending("sub-1");
        provider.holdProfile(user.id(), "sub-1").completeOnboarding();
        when(activation.activate(user.id(), token("sub-1"), KEY, CORRELATION)).thenReturn(Optional.of(user));

        assertThat(onboarding.complete(token("sub-1"), KEY, CORRELATION)).isSameAs(user);

        verifyNoInteractions(checks);
    }

    @Test
    void aPartialOrMissingOrDisabledProviderSetupStaysPending() {
        CrmUser passwordOnly = pending("sub-password-only");
        provider.holdProfile(passwordOnly.id(), "sub-password-only").completePasswordSetup();
        CrmUser totpOnly = pending("sub-totp-only");
        provider.holdProfile(totpOnly.id(), "sub-totp-only").verifyTotp();
        pending("sub-no-profile");
        CrmUser disabled = pending("sub-disabled");
        provider.holdProfile(disabled.id(), "sub-disabled").completeOnboarding();
        provider.disableUser(disabled.id());

        for (String subject : List.of("sub-password-only", "sub-totp-only", "sub-no-profile", "sub-disabled")) {
            assertThatThrownBy(() -> onboarding.complete(token(subject), KEY, CORRELATION))
                    .as(subject)
                    .isInstanceOf(OnboardingIncompleteException.class);
        }
        verifyNoInteractions(activation, checks);
    }

    @Test
    void aProviderProfileHoldingAnotherSubjectIsRefused() {
        CrmUser user = pending("sub-1");
        provider.holdProfile(user.id(), "sub-other").completeOnboarding();

        assertThatThrownBy(() -> onboarding.complete(token("sub-1"), KEY, CORRELATION))
                .isInstanceOfSatisfying(ActorAuthorizationException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(DenialReason.ACCOUNT_UNKNOWN));
        verifyNoInteractions(activation);
    }

    @Test
    void aProviderOutageFailsClosedAndActivatesNothing() {
        CrmUser user = pending("sub-1");
        provider.holdProfile(user.id(), "sub-1").completeOnboarding();
        provider.scriptThrow(Operation.FIND_USER, user.id(), new IdentityProviderUnavailableException("PROVIDER_UNREACHABLE"));

        assertThatThrownBy(() -> onboarding.complete(token("sub-1"), KEY, CORRELATION))
                .isInstanceOf(IdentityProviderUnavailableException.class);
        verifyNoInteractions(activation);
    }

    @Test
    void aTokenBoundToNoUserIsRefused() {
        when(users.findByCognitoSub("sub-unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> onboarding.complete(token("sub-unknown"), KEY, CORRELATION))
                .isInstanceOfSatisfying(ActorAuthorizationException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(DenialReason.ACCOUNT_UNKNOWN));
        verifyNoInteractions(activation, checks);
    }

    @Test
    void anAlreadyOnboardedCallerGetsExactlyWhatTheEntryCheckGrants() {
        CrmUser user = pending("sub-1");
        user.activate("sub-1", NOW.minusSeconds(30));
        when(checks.check(token("sub-1"), SessionActivity.none(), CORRELATION))
                .thenReturn(AuthorizationDecision.granted(user.id(), Role.AGENT, AccountStatus.ACTIVE));
        when(users.findInDirectoryById(user.id())).thenReturn(Optional.of(user));

        assertThat(onboarding.complete(token("sub-1"), KEY, CORRELATION)).isSameAs(user);

        assertThat(provider.callsFor(user.id())).isEmpty();
        verifyNoInteractions(activation);
    }

    @Test
    void aNonPendingCallerTheEntryCheckRefusesIsRefusedForTheSameReason() {
        CrmUser deleted = pending("sub-1");
        deleted.softDelete(NOW.minusSeconds(30));
        when(checks.check(any(), any(), any())).thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThatThrownBy(() -> onboarding.complete(token("sub-1"), KEY, CORRELATION))
                .isInstanceOfSatisfying(ActorAuthorizationException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(DenialReason.ACCOUNT_NOT_ACTIVE));
        assertThat(provider.callsFor(deleted.id())).isEmpty();
        verifyNoInteractions(activation);
    }

    @Test
    void losingAConcurrentCompletionFallsBackToTheEntryCheck() {
        CrmUser user = pending("sub-1");
        provider.holdProfile(user.id(), "sub-1").completeOnboarding();
        when(activation.activate(user.id(), token("sub-1"), KEY, CORRELATION)).thenReturn(Optional.empty());
        when(checks.check(token("sub-1"), SessionActivity.none(), CORRELATION))
                .thenReturn(AuthorizationDecision.granted(user.id(), Role.AGENT, AccountStatus.ACTIVE));
        when(users.findInDirectoryById(user.id())).thenReturn(Optional.of(user));

        assertThat(onboarding.complete(token("sub-1"), KEY, CORRELATION)).isSameAs(user);

        verify(checks).check(token("sub-1"), SessionActivity.none(), CORRELATION);
    }
}
