package com.scrooge.crm.usermanagement.domain.session;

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
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What establishing a session writes, and the backstops against establishing one wrongly.
 *
 * <p><b>The repository and append service are Mockito mocks.</b> The unique index, the
 * {@code MANDATORY} propagation and the atomicity of the session with its login event are
 * proven in {@code SessionEstablishmentIT}.
 */
class SessionLifecycleServiceTest {

    private static final Instant AUTH_TIME = Instant.parse("2026-09-12T01:00:00Z");
    private static final Instant NOW = AUTH_TIME.plusSeconds(10);
    private static final CorrelationId CORRELATION = new CorrelationId("req-login");

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final AuditAppendService auditAppend = mock(AuditAppendService.class);
    private final SessionLifecycleService service = new SessionLifecycleService(
            sessions, auditAppend, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser activeUser(String cognitoSub) {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Ada", "Lovelace", "ada@example.test", Role.AGENT,
                AUTH_TIME.minusSeconds(3600));
        user.activate(cognitoSub, AUTH_TIME.minusSeconds(1800));
        return user;
    }

    private void saveReturnsItsArgument() {
        when(sessions.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void anEstablishedSessionIsAnchoredAtTheOriginalAuthenticationTime() {
        saveReturnsItsArgument();
        CrmUser user = activeUser("subject-1");
        SessionIdentity identity = new SessionIdentity("subject-1", "family-1", AUTH_TIME);

        CrmSession session = service.establish(user, identity, CORRELATION);

        assertThat(session.userId()).isEqualTo(user.id());
        assertThat(session.cognitoSub()).isEqualTo("subject-1");
        assertThat(session.originJti()).isEqualTo("family-1");
        assertThat(session.authenticatedAt()).isEqualTo(AUTH_TIME);
        assertThat(session.lastActivityAt()).isEqualTo(AUTH_TIME);
        assertThat(session.createdAt()).isEqualTo(NOW);
        assertThat(session.status()).isEqualTo(SessionStatus.ACTIVE);
    }

    @Test
    void establishingASessionRecordsOneLoginDatedAtTheOriginalAuthenticationTime() {
        saveReturnsItsArgument();
        CrmUser user = activeUser("subject-1");
        SessionIdentity identity = new SessionIdentity("subject-1", "family-1", AUTH_TIME);

        service.establish(user, identity, CORRELATION);

        verify(auditAppend).appendOccurredAt(
                AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, identity),
                AuditAction.LOGIN_SUCCEEDED,
                AuditOutcome.SUCCEEDED,
                user.id(),
                user.id(),
                AUTH_TIME,
                CORRELATION,
                AuditPayload.empty());
    }

    @Test
    void aUserWithoutProtectedAccessIsNeverGivenASession() {
        CrmUser user = activeUser("subject-1");
        user.disable(NOW);

        assertThatThrownBy(() -> service.establish(user, new SessionIdentity("subject-1", "family-1", AUTH_TIME), CORRELATION))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(sessions, auditAppend);
    }

    @Test
    void aTokenSubjectNotBoundToTheUserIsNeverGivenASession() {
        CrmUser user = activeUser("subject-1");

        assertThatThrownBy(() -> service.establish(user, new SessionIdentity("other-subject", "family-1", AUTH_TIME), CORRELATION))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(sessions, auditAppend);
    }

    @Test
    void singleSessionTerminationRejectsAnAccountWideReason() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.terminate(UUID.randomUUID(), SessionTerminationReason.PASSWORD_CHANGED));
    }

    @Test
    void accountWideTerminationRejectsLogout() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.terminateAllForUser(activeUser("subject-1"), SessionTerminationReason.LOGOUT));
    }

    @Test
    void accountWideTerminationRevokesUnusedTokensEvenWhenNoSessionRowsExist() {
        CrmUser user = activeUser("subject-1");
        when(sessions.findActiveByUserIdForUpdate(user.id())).thenReturn(List.of());

        assertThat(service.terminateAllForUser(user, SessionTerminationReason.PASSWORD_CHANGED)).isZero();

        assertThat(user.rejectsAuthentication(AUTH_TIME)).isTrue();
    }
}
