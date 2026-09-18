package com.scrooge.crm.usermanagement.domain.emailchange;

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
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailChangeRequestServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");
    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final EmailChangeRequestRepository requests = mock(EmailChangeRequestRepository.class);
    private final CrmEmailReservationRepository reservations = mock(CrmEmailReservationRepository.class);
    private final NotificationOutboxRepository notifications = mock(NotificationOutboxRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final EmailChangeRequestService service = new EmailChangeRequestService(authorization, requests, reservations,
            notifications, new EmailChangeCodes(() -> "test-secret".getBytes(StandardCharsets.UTF_8)), audit,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void anAuthorisedRequestReservesTheAddressAndEnqueuesOneCodeNotification() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        CorrelationId correlation = new CorrelationId("request-1");
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate("new@bank.com")).thenReturn(Optional.empty());
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        EmailChangeRequest request = service.request(actor, agent.id(), "New@bank.com", "key-1", correlation);

        assertThat(request.status()).isEqualTo(EmailChangeStatus.PENDING);
        assertThat(request.proposedEmailNormalized()).isEqualTo("new@bank.com");
        assertThat(request.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        verify(reservations).saveAndFlush(any(CrmEmailReservation.class));
        verify(notifications).saveAndFlush(any(NotificationOutbox.class));
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, "key-1"),
                AuditAction.USER_EMAIL_CHANGE_REQUESTED, AuditOutcome.SUCCEEDED, admin.id(), agent.id(), correlation,
                AuditPayload.empty());
    }

    @Test
    void aRepeatForTheSameAddressReissuesTheExistingPendingRequest() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        EmailChangeRequest existing = EmailChangeRequest.pending(agent.id(), admin.id(), "new@bank.com", new byte[] {1},
                NOW.plusSeconds(60), NOW.minusSeconds(1));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.of(existing));

        EmailChangeRequest replay = service.request(actor, agent.id(), "NEW@bank.com", "key-2", new CorrelationId("request-2"));

        assertThat(replay).isSameAs(existing);
        assertThat(replay.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        verify(notifications).saveAndFlush(any(NotificationOutbox.class));
    }

    @Test
    void aRetryWithTheSameIdempotencyKeyReturnsTheOriginalRequestWithoutAnotherDelivery() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        AuditIdempotencyKey key = AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, "same-key");
        EmailChangeRequest existing = EmailChangeRequest.pending(agent.id(), admin.id(), "new@bank.com", new byte[] {1},
                NOW.plusSeconds(60), NOW);
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findByUserIdAndInitiationIdempotencyKeyForUpdate(agent.id(), key.value())).thenReturn(Optional.of(existing));

        EmailChangeRequest replay = service.request(actor, agent.id(), "different@bank.com", "same-key", new CorrelationId("request-2"));

        assertThat(replay).isSameAs(existing);
        verifyNoInteractions(notifications, reservations, audit);
    }

    @Test
    void aDifferentAddressExpiresThePendingRequestAndReleasesOnlyItsReservation() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        EmailChangeRequest existing = EmailChangeRequest.pending(agent.id(), admin.id(), "old-new@bank.com", new byte[] {1},
                NOW.plusSeconds(60), NOW.minusSeconds(1));
        CrmEmailReservation oldReservation = CrmEmailReservation.pending("old-new@bank.com", agent.id(), existing.id(), NOW.minusSeconds(1));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.of(existing));
        when(reservations.findByPendingRequestIdForUpdate(existing.id())).thenReturn(Optional.of(oldReservation));
        when(reservations.findByEmailNormalizedForUpdate("replacement@bank.com")).thenReturn(Optional.empty());
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        EmailChangeRequest replacement = service.request(actor, agent.id(), "replacement@bank.com", "key-3", new CorrelationId("request-3"));

        assertThat(existing.status()).isEqualTo(EmailChangeStatus.EXPIRED);
        assertThat(replacement.id()).isNotEqualTo(existing.id());
        verify(reservations).delete(oldReservation);
    }

    @Test
    void anExpiredRequestIsReleasedLazilyBeforeTheSameAddressIsRequestedAgain() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        EmailChangeRequest expired = EmailChangeRequest.pending(agent.id(), admin.id(), "again@bank.com", new byte[] {1},
                NOW, NOW.minusSeconds(1800));
        CrmEmailReservation oldReservation = CrmEmailReservation.pending("again@bank.com", agent.id(), expired.id(), NOW.minusSeconds(1800));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.of(expired));
        when(reservations.findByPendingRequestIdForUpdate(expired.id())).thenReturn(Optional.of(oldReservation));
        when(reservations.findByEmailNormalizedForUpdate("again@bank.com")).thenReturn(Optional.empty());
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        EmailChangeRequest fresh = service.request(actor, agent.id(), "again@bank.com", "key-4", new CorrelationId("request-4"));

        assertThat(expired.status()).isEqualTo(EmailChangeStatus.EXPIRED);
        assertThat(fresh.id()).isNotEqualTo(expired.id());
        verify(reservations).delete(oldReservation);
    }

    @Test
    void anExpiredReservationHeldByAnotherUsersRequestIsReleasedBeforeClaimingIt() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        UUID otherUserId = UUID.randomUUID();
        EmailChangeRequest expired = EmailChangeRequest.pending(otherUserId, admin.id(), "available@bank.com", new byte[] {1},
                NOW, NOW.minusSeconds(1800));
        CrmEmailReservation reservation = CrmEmailReservation.pending("available@bank.com", otherUserId, expired.id(), NOW.minusSeconds(1800));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate("available@bank.com"))
                .thenReturn(Optional.of(reservation), Optional.empty());
        when(requests.findByIdForUpdate(expired.id())).thenReturn(Optional.of(expired));
        when(reservations.findByPendingRequestIdForUpdate(expired.id())).thenReturn(Optional.of(reservation));
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        EmailChangeRequest request = service.request(actor, agent.id(), "available@bank.com", "key-4b", new CorrelationId("request-4b"));

        assertThat(expired.status()).isEqualTo(EmailChangeStatus.EXPIRED);
        verify(reservations).delete(reservation);
        verify(reservations).saveAndFlush(any(CrmEmailReservation.class));
        assertThat(request.proposedEmailNormalized()).isEqualTo("available@bank.com");
    }

    @Test
    void aRootChangingItsOwnEmailNeedsAFreshAuthentication() {
        CrmUser root = active(Role.ROOT_ADMIN);
        Actor actor = new Actor(root.id(), root.role(), new SessionIdentity(root.cognitoSub(), "family", NOW.minusSeconds(300)));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, root.id())).thenReturn(new AuthorizedTarget(root, root));

        assertThatThrownBy(() -> service.request(actor, root.id(), "new-root@bank.com", "key-5", new CorrelationId("request-5")))
                .isInstanceOf(ReauthenticationRequiredException.class);
    }

    @Test
    void theSameUserCanVerifyASwitchBackToTheirOwnFormerAddress() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = new Actor(admin.id(), admin.role(), new SessionIdentity(admin.cognitoSub(), "family", NOW.minusSeconds(30)));
        CrmEmailReservation former = CrmEmailReservation.retained("former@bank.com", agent.id(), NOW.minusSeconds(3600));
        when(authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(requests.findCurrentByUserIdForUpdate(agent.id())).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate("former@bank.com")).thenReturn(Optional.of(former));
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        EmailChangeRequest request = service.request(actor, agent.id(), "former@bank.com", "key-6", new CorrelationId("request-6"));

        assertThat(former.pendingRequestId()).isEqualTo(request.id());
        assertThat(former.retainedBeforePending()).isTrue();
    }

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = role == Role.ROOT_ADMIN
                ? CrmUser.bootstrapRoot(id, "Ada", "Lovelace", id + "@bank.com", NOW.minusSeconds(3600))
                : CrmUser.invite(id, "Ada", "Lovelace", id + "@bank.com", role, NOW.minusSeconds(3600));
        user.bindIdentitySubject("sub-" + id, NOW.minusSeconds(1800));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        return user;
    }
}
