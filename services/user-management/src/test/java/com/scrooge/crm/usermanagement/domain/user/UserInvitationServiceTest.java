package com.scrooge.crm.usermanagement.domain.user;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Creation and resend change only what the locked recheck allows, commit the user, its identity
 * command and its audit record as one unit, and converge on replay.
 *
 * <p><b>The recheck, repositories, command outbox and audit journal are Mockito mocks.</b> Locking,
 * the email constraint, transaction membership and the stored rows are proven in
 * {@code UserInvitationApiIT}.
 */
class UserInvitationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");
    private static final String KEY = "request-key-1";
    private static final NewUser NEW_AGENT = new NewUser(new UserName("Grace", "Hopper"), "Grace@Example.test", Role.AGENT);

    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final IdentityCommandService identityCommands = mock(IdentityCommandService.class);
    private final IdentityCommandOutboxRepository identityCommandOutbox = mock(IdentityCommandOutboxRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final AuditOutboxRepository auditOutbox = mock(AuditOutboxRepository.class);
    private final CrmEmailReservationRepository reservations = mock(CrmEmailReservationRepository.class);
    private final UserInvitationService invitations = new UserInvitationService(
            authorization, users, identityCommands, identityCommandOutbox, audit, auditOutbox, reservations,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
        user.activate("sub-" + id, NOW.minus(Duration.ofHours(1)));
        return user;
    }

    private static CrmUser pending(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
        user.bindIdentitySubject("sub-" + id, NOW.minus(Duration.ofHours(1)));
        return user;
    }

    private static Actor signedIn(CrmUser user) {
        return new Actor(user.id(), user.role(), new SessionIdentity(user.cognitoSub(), "family-" + user.id(), NOW.minusSeconds(60)));
    }

    private static IdentityCommandOutbox command(UUID userId, IdentityCommandType type, IdentityCommandKey key) {
        return IdentityCommandOutbox.pending(userId, type, key, 1, NOW);
    }

    @Test
    void anAuthorisedCreationSavesAPendingUserEnqueuesItsProvisioningAndAuditsIt() {
        CrmUser admin = active(Role.ADMIN);
        Actor actor = signedIn(admin);
        when(authorization.authorizeCreation(actor, Role.AGENT)).thenReturn(admin);
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(identityCommands.enqueue(any(), eq(IdentityCommandType.CREATE_USER), any())).thenAnswer(invocation ->
                command(invocation.getArgument(0), IdentityCommandType.CREATE_USER, invocation.getArgument(2)));

        IdentityCommandOutbox result = invitations.create(actor, NEW_AGENT, KEY, CORRELATION);

        ArgumentCaptor<CrmUser> saved = ArgumentCaptor.forClass(CrmUser.class);
        verify(users).saveAndFlush(saved.capture());
        CrmUser created = saved.getValue();
        assertThat(created.status()).isEqualTo(AccountStatus.PENDING);
        assertThat(created.role()).isEqualTo(Role.AGENT);
        assertThat(created.email()).isEqualTo("Grace@Example.test");
        assertThat(created.emailNormalized()).isEqualTo("grace@example.test");
        assertThat(created.cognitoSub()).isNull();
        assertThat(created.id()).isNotEqualTo(admin.id());
        assertThat(result.userId()).isEqualTo(created.id());
        verify(reservations).saveAndFlush(any(CrmEmailReservation.class));
        verify(users).existsByEmailNormalized("grace@example.test");
        verify(identityCommands).enqueue(created.id(), IdentityCommandType.CREATE_USER,
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, created.id()));
        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, KEY),
                AuditAction.USER_CREATED,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                created.id(),
                CORRELATION,
                AuditPayload.of(AuditChangeSet.of(
                        AuditChange.set(AuditField.FIRST_NAME, "Grace"),
                        AuditChange.set(AuditField.LAST_NAME, "Hopper"),
                        AuditChange.set(AuditField.EMAIL, "Grace@Example.test"),
                        AuditChange.set(AuditField.ROLE, "AGENT"),
                        AuditChange.set(AuditField.ACCOUNT_STATUS, "PENDING"))));
    }

    @Test
    void aRefusedCreationLooksUpNoEmailAndChangesNothing() {
        CrmUser admin = active(Role.ADMIN);
        when(authorization.authorizeCreation(any(), any()))
                .thenThrow(new OperationNotPermittedException(UserOperation.CREATE_USER));
        NewUser newAdmin = new NewUser(new UserName("Eve", "Admin"), "eve@example.test", Role.ADMIN);

        assertThatThrownBy(() -> invitations.create(signedIn(admin), newAdmin, KEY, CORRELATION))
                .isInstanceOf(OperationNotPermittedException.class);
        verifyNoInteractions(users, auditOutbox, identityCommands, audit);
    }

    @Test
    void aReservedEmailIsRefusedAfterThePermissionCheckAndChangesNothing() {
        CrmUser admin = active(Role.ADMIN);
        Actor actor = signedIn(admin);
        when(authorization.authorizeCreation(actor, Role.AGENT)).thenReturn(admin);
        when(users.existsByEmailNormalized("grace@example.test")).thenReturn(true);

        assertThatThrownBy(() -> invitations.create(actor, NEW_AGENT, KEY, CORRELATION))
                .isInstanceOf(EmailUnavailableException.class);
        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(identityCommands, audit);
    }

    @Test
    void aReplayedCreationReturnsTheOriginalCommandAndCreatesNoSecondUser() {
        CrmUser admin = active(Role.ADMIN);
        Actor actor = signedIn(admin);
        UUID createdId = UUID.randomUUID();
        AuditIdempotencyKey auditKey = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, KEY);
        AuditPayload payload = UserInvitationService.creationPayload(NEW_AGENT);
        AuditOutbox earlier = AuditOutbox.pending(AuditEvent.of(UUID.randomUUID(), AuditAction.USER_CREATED,
                AuditOutcome.SUCCEEDED, admin.id(), createdId, NOW, CORRELATION, payload), auditKey, NOW);
        IdentityCommandKey commandKey = IdentityCommandKey.once(IdentityCommandType.CREATE_USER, createdId);
        IdentityCommandOutbox original = command(createdId, IdentityCommandType.CREATE_USER, commandKey);
        when(authorization.authorizeCreation(actor, Role.AGENT)).thenReturn(admin);
        when(auditOutbox.findByIdempotencyKey(auditKey.value())).thenReturn(Optional.of(earlier));
        when(identityCommandOutbox.findByIdempotencyKey(commandKey.value())).thenReturn(Optional.of(original));

        assertThat(invitations.create(actor, NEW_AGENT, KEY, CORRELATION).id()).isEqualTo(original.id());

        // Re-appending the same content is what refuses a replay by another actor or with other details.
        verify(audit).append(auditKey, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, admin.id(), createdId, CORRELATION, payload);
        verify(users, never()).existsByEmailNormalized(any());
        verify(users, never()).saveAndFlush(any());
        // Read, never enqueued: enqueue would lock the created user's row after the actor's session row,
        // inverting the user-rows-then-session lock order every mutation shares.
        verifyNoInteractions(identityCommands);
    }

    @Test
    void aResendForAPendingUserAuditsItAndEnqueuesARequestKeyedCommand() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser invited = pending(Role.AGENT);
        Actor actor = signedIn(admin);
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESEND_INVITATION, invited.id(), KEY);
        IdentityCommandOutbox resend = command(invited.id(), IdentityCommandType.RESEND_INVITATION, commandKey);
        when(authorization.authorize(actor, UserOperation.RESEND_INVITATION, invited.id())).thenReturn(new AuthorizedTarget(admin, invited));
        when(identityCommands.enqueue(invited.id(), IdentityCommandType.RESEND_INVITATION, commandKey)).thenReturn(resend);

        assertThat(invitations.resend(actor, invited.id(), KEY, CORRELATION)).isSameAs(resend);

        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_INVITATION_RESENT, KEY),
                AuditAction.USER_INVITATION_RESENT,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                invited.id(),
                CORRELATION,
                AuditPayload.empty());
    }

    @Test
    void aResendForAUserWhoIsNoLongerPendingIsRefusedAndRecordsNothing() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser onboarded = active(Role.AGENT);
        when(authorization.authorize(any(), eq(UserOperation.RESEND_INVITATION), eq(onboarded.id())))
                .thenReturn(new AuthorizedTarget(admin, onboarded));

        assertThatThrownBy(() -> invitations.resend(signedIn(admin), onboarded.id(), KEY, CORRELATION))
                .isInstanceOf(UserNotPendingException.class);
        verifyNoInteractions(audit, identityCommands);
    }

    @Test
    void aReplayedResendReturnsTheOriginalCommandEvenAfterTheUserOnboarded() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser onboarded = active(Role.AGENT);
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESEND_INVITATION, onboarded.id(), KEY);
        IdentityCommandOutbox original = command(onboarded.id(), IdentityCommandType.RESEND_INVITATION, commandKey);
        when(authorization.authorize(any(), eq(UserOperation.RESEND_INVITATION), eq(onboarded.id())))
                .thenReturn(new AuthorizedTarget(admin, onboarded));
        when(identityCommandOutbox.findByIdempotencyKey(commandKey.value())).thenReturn(Optional.of(original));
        when(identityCommands.enqueue(onboarded.id(), IdentityCommandType.RESEND_INVITATION, commandKey)).thenReturn(original);

        assertThat(invitations.resend(signedIn(admin), onboarded.id(), KEY, CORRELATION)).isSameAs(original);
    }

    @Test
    void aRefusedResendRecordsNothing() {
        CrmUser admin = active(Role.ADMIN);
        UUID otherAdmin = UUID.randomUUID();
        when(authorization.authorize(any(), eq(UserOperation.RESEND_INVITATION), eq(otherAdmin)))
                .thenThrow(new OperationNotPermittedException(UserOperation.RESEND_INVITATION));

        assertThatThrownBy(() -> invitations.resend(signedIn(admin), otherAdmin, KEY, CORRELATION))
                .isInstanceOf(OperationNotPermittedException.class);
        verifyNoInteractions(identityCommandOutbox, audit, identityCommands);
    }
}
