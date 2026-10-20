package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryIncompleteException;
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

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MfaRecoveryCompletionServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-16T06:00:00Z");
    private final IdentityProviderPort provider = mock(IdentityProviderPort.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final IdentityCommandOutboxRepository commands = mock(IdentityCommandOutboxRepository.class);
    private final MfaRecoveryCompletionService service = new MfaRecoveryCompletionService(provider, users, sessions, audit,
            Clock.fixed(NOW, ZoneOffset.UTC), commands);

    private static CrmUser recoveringUser() {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", Role.AGENT, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        user.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.MFA_RECOVERY, NOW.minusSeconds(60));
        return user;
    }

    @Test
    void verifiedReplacementTotpClearsTheMarkerTerminatesSessionsAndAuditsCompletion() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        UUID transitionId = user.credentialTransitionId();
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, true)));

        IdentityCommandOutbox reset = completedReset(user);
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(reset));
        service.complete(identity, new CorrelationId("completion-correlation"));

        assertThat(user.credentialTransitionId()).isNull();
        verify(sessions).terminateAllForUser(user, SessionTerminationReason.MFA_RECOVERED);
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_COMPLETED, transitionId.toString()),
                AuditAction.MFA_RECOVERY_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(),
                new CorrelationId("completion-correlation"), AuditPayload.empty());
    }

    @Test
    void staleAuthenticationCannotCompleteRecoveryOrReadTheProvider() {
        CrmUser user = recoveringUser();
        SessionIdentity stale = new SessionIdentity(user.cognitoSub(), "old-family", NOW.minusSeconds(60));
        when(users.findByCognitoSubForUpdate(stale.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));

        assertThatThrownBy(() -> service.complete(stale, new CorrelationId("completion-correlation")))
                .isInstanceOfSatisfying(MfaRecoveryIncompleteException.class,
                        exception -> assertThat(exception.code()).isEqualTo("MFA_RECOVERY_REAUTHENTICATION_REQUIRED"));
        verifyNoInteractions(provider, sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }
    private static IdentityCommandOutbox completedReset(CrmUser user) {
        IdentityCommandOutbox command = IdentityCommandOutbox.pending(user.id(), IdentityCommandType.RESET_MFA,
                IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, user.id(), "reset"), 1, NOW.minusSeconds(60));
        command.claim("dispatcher", NOW.minusSeconds(50));
        command.complete(NOW.minusSeconds(40));
        return command;
    }

    @Test
    void completionCannotOvertakeTheProviderReset() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> service.complete(identity, CorrelationId.fresh()))
                .isInstanceOfSatisfying(MfaRecoveryIncompleteException.class,
                        exception -> assertThat(exception.code()).isEqualTo("MFA_RECOVERY_RESET_PENDING"));
        verifyNoInteractions(provider, sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }

    @Test
    void recoveryStatusNeverReportsADisabledAccountAsReadyForSetup() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "any-family", NOW.minusSeconds(30));
        when(users.findByCognitoSub(identity.subject())).thenReturn(Optional.of(user));
        assertThat(service.isRequired(identity)).isTrue();
        user.disable(NOW);
        assertThat(service.isRequired(identity)).isFalse();
        verifyNoInteractions(provider, sessions, audit, commands);
    }

    @Test
    void onlyAnUnverifiedReplacementReportsMissingAuthenticatorSetup() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, false)));
        when(provider.activateRegisteredTotp(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, false)));
        assertThatThrownBy(() -> service.complete(identity, CorrelationId.fresh()))
                .isInstanceOfSatisfying(MfaRecoveryIncompleteException.class,
                        exception -> assertThat(exception.code()).isEqualTo("MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED"));
        verifyNoInteractions(sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }

    @Test
    void registeredReplacementIsActivatedAndReadBackBeforeRecoveryCompletes() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, false)));
        when(provider.activateRegisteredTotp(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, true)));

        service.complete(identity, CorrelationId.fresh());

        verify(provider).activateRegisteredTotp(user.id());
        assertThat(user.credentialTransitionId()).isNull();
        verify(sessions).terminateAllForUser(user, SessionTerminationReason.MFA_RECOVERED);
    }

    @Test
    void activationCannotCompleteRecoveryForADifferentIdentity() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, false)));
        when(provider.activateRegisteredTotp(user.id())).thenReturn(Optional.of(new IdentityProfile("another-subject", true, false, true)));
        assertThatThrownBy(() -> service.complete(identity, CorrelationId.fresh())).isInstanceOf(MfaRecoveryIncompleteException.class);
        verifyNoInteractions(sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }

    @Test
    void initialIdentityMismatchNeverAttemptsActivation() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile("another-subject", true, false, false)));
        assertThatThrownBy(() -> service.complete(identity, CorrelationId.fresh())).isInstanceOf(MfaRecoveryIncompleteException.class);
        verify(provider, never()).activateRegisteredTotp(user.id());
        verifyNoInteractions(sessions, audit);
    }

    @Test
    void activationOutageDoesNotClaimSetupIsMissingOrClearTheRecoveryBlock() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA))
                .thenReturn(Optional.of(completedReset(user)));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, false)));
        when(provider.activateRegisteredTotp(user.id())).thenThrow(new IdentityProviderUnavailableException("PROVIDER_UNREACHABLE"));
        assertThatThrownBy(() -> service.complete(identity, CorrelationId.fresh())).isInstanceOf(IdentityProviderUnavailableException.class);
        verifyNoInteractions(sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }

}
