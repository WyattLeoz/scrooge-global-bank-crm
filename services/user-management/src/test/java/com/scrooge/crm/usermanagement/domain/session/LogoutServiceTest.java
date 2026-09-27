package com.scrooge.crm.usermanagement.domain.session;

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

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.user.Role;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The logout transaction delegates enforcement to the session and audit boundaries. */
class LogoutServiceTest {

    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final AuthorizationCheckService checks = mock(AuthorizationCheckService.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final LogoutService service = new LogoutService(authorization, checks, sessions, audit);

    @Test
    void terminatesOnlyTheAuthorisedSessionAndAppendsItsSessionKeyedAudit() {
        SessionIdentity identity = new SessionIdentity("subject-1", "family-1", Instant.parse("2026-09-15T00:00:00Z"));
        UUID userId = UUID.randomUUID();
        CrmSession session = CrmSession.open(UUID.randomUUID(), userId, identity, identity.authenticatedAt());
        when(authorization.authorizeOwnLogout(identity)).thenReturn(session);
        when(checks.check(eq(identity), eq(SessionActivity.none()), any(CorrelationId.class)))
                .thenReturn(AuthorizationDecision.granted(userId, Role.AGENT, AccountStatus.ACTIVE));

        service.logout(identity, new CorrelationId("logout-1"));

        verify(sessions).terminate(session.id(), SessionTerminationReason.LOGOUT);
        verify(audit).append(
                eq(AuditIdempotencyKey.forSession(AuditAction.LOGOUT_SUCCEEDED, identity)),
                eq(AuditAction.LOGOUT_SUCCEEDED),
                eq(AuditOutcome.SUCCEEDED),
                eq(userId),
                eq(userId),
                any(CorrelationId.class),
                eq(AuditPayload.empty()));
    }

    @Test
    void aReplayUsesTheSameSessionAuditIdentity() {
        SessionIdentity identity = new SessionIdentity("subject-1", "family-1", Instant.parse("2026-09-15T00:00:00Z"));
        UUID userId = UUID.randomUUID();
        CrmSession terminated = CrmSession.open(UUID.randomUUID(), userId, identity, identity.authenticatedAt());
        terminated.terminate(SessionTerminationReason.LOGOUT, Instant.parse("2026-09-15T00:01:00Z"));
        when(authorization.authorizeOwnLogout(identity)).thenReturn(terminated);
        when(checks.check(eq(identity), eq(SessionActivity.none()), any(CorrelationId.class)))
                .thenReturn(AuthorizationDecision.denied(AuthorizationDecision.DenialReason.SESSION_TERMINATED));

        service.logout(identity, new CorrelationId("logout-1"));
        service.logout(identity, new CorrelationId("logout-2"));

        verify(sessions, times(2)).terminate(terminated.id(), SessionTerminationReason.LOGOUT);
        verify(audit, times(2)).append(
                eq(AuditIdempotencyKey.forSession(AuditAction.LOGOUT_SUCCEEDED, identity)),
                eq(AuditAction.LOGOUT_SUCCEEDED),
                eq(AuditOutcome.SUCCEEDED),
                eq(userId),
                eq(userId),
                any(CorrelationId.class),
                eq(AuditPayload.empty()));
    }
}
