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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Redemption behaviour at the service seam; transaction persistence is covered by the API integration tier. */
class EmailChangeVerificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final EmailChangeRequestRepository requests = mock(EmailChangeRequestRepository.class);
    private final CrmEmailReservationRepository reservations = mock(CrmEmailReservationRepository.class);
    private final SessionLifecycleService lifecycle = mock(SessionLifecycleService.class);
    private final IdentityCommandService commands = mock(IdentityCommandService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final EmailChangeCodes codes = new EmailChangeCodes(() -> "test-secret".getBytes(StandardCharsets.UTF_8));
    private final EmailChangeVerificationService service = new EmailChangeVerificationService(users, sessions, requests, reservations,
            codes, SessionPolicy.defaults(), lifecycle, commands, audit, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aCorrectCodeBeginsApplyingTerminatesAllSessionsAndQueuesProviderActivation() {
        CrmUser user = activeUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family", NOW.minusSeconds(60));
        CrmSession session = CrmSession.open(UUID.randomUUID(), user.id(), identity, NOW.minusSeconds(60));
        UUID requestId = UUID.randomUUID();
        String code = codes.codeFor(requestId, NOW.plusSeconds(60));
        EmailChangeRequest request = EmailChangeRequest.pending(requestId, user.id(), user.id(), "new@bank.com",
                codes.verificationHash(requestId, code), NOW.plusSeconds(60), NOW.minusSeconds(1));
        when(users.findAllByIdForUpdate(List.of(user.id()))).thenReturn(List.of(user));
        when(sessions.findByOriginJtiForUpdate(identity.originJti())).thenReturn(Optional.of(session));
        when(requests.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));

        assertThat(service.verify(identity, user.id(), requestId, code)).isSameAs(request);

        assertThat(request.status()).isEqualTo(EmailChangeStatus.APPLYING);
        assertThat(user.credentialTransitionId()).isEqualTo(requestId);
        verify(lifecycle).terminateAllForUser(user.id(), SessionTerminationReason.EMAIL_CHANGE_ACTIVATED);
        verify(commands).enqueue(eq(user.id()), eq(IdentityCommandType.ACTIVATE_EMAIL), any(IdentityCommandKey.class));
    }

    @Test
    void aFifthWrongCodeFailsTheRequestAndReleasesANewPendingReservation() {
        CrmUser user = activeUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family", NOW.minusSeconds(60));
        CrmSession session = CrmSession.open(UUID.randomUUID(), user.id(), identity, NOW.minusSeconds(60));
        UUID requestId = UUID.randomUUID();
        String correct = codes.codeFor(requestId, NOW.plusSeconds(60));
        EmailChangeRequest request = EmailChangeRequest.pending(requestId, user.id(), user.id(), "new@bank.com",
                codes.verificationHash(requestId, correct), NOW.plusSeconds(60), NOW.minusSeconds(1));
        CrmEmailReservation reservation = CrmEmailReservation.pending("new@bank.com", user.id(), requestId, NOW);
        when(users.findAllByIdForUpdate(List.of(user.id()))).thenReturn(List.of(user));
        when(sessions.findByOriginJtiForUpdate(identity.originJti())).thenReturn(Optional.of(session));
        when(requests.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
        when(reservations.findByPendingRequestIdForUpdate(requestId)).thenReturn(Optional.of(reservation));

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> service.verify(identity, user.id(), requestId, "00000000"))
                    .isInstanceOf(EmailChangeVerificationException.class)
                    .hasMessage("VERIFICATION_CODE_INVALID");
        }
        assertThatThrownBy(() -> service.verify(identity, user.id(), requestId, "00000000"))
                .isInstanceOf(EmailChangeVerificationException.class)
                .hasMessage("VERIFICATION_ATTEMPTS_EXHAUSTED");

        assertThat(request.status()).isEqualTo(EmailChangeStatus.FAILED);
        assertThat(request.failedAttempts()).isEqualTo(5);
        verify(reservations).delete(reservation);
    }

    private static CrmUser activeUser() {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@bank.com", Role.AGENT, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        return user;
    }
}
