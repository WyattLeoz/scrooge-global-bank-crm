package com.scrooge.crm.usermanagement.domain.user;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.audit.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.clienttransition.CompletedPromotionReleasePort;
import com.scrooge.crm.usermanagement.domain.promotion.*;
import com.scrooge.crm.usermanagement.domain.session.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class UserDemotionServiceTest {
    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final PromotionTransitionRepository promotions = mock(PromotionTransitionRepository.class);
    private final CompletedPromotionReleasePort clients = mock(CompletedPromotionReleasePort.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final AuditOutboxRepository receipts = mock(AuditOutboxRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private static final Instant NOW = Instant.parse("2026-10-26T10:00:00Z");
    private final UserDemotionService service = new UserDemotionService(authorization, promotions, clients, sessions,
            audit, receipts, manager, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID rootId = UUID.randomUUID();
    private final Actor root = new Actor(rootId, Role.ROOT_ADMIN, new SessionIdentity("root", "session", NOW.minusSeconds(60)));
    private CrmUser admin;

    @BeforeEach void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        admin = CrmUser.invite(UUID.randomUUID(), "Test", "Admin", "admin@example.test", Role.ADMIN, NOW.minusSeconds(120));
        admin.activate("admin-sub", NOW.minusSeconds(90));
        when(authorization.authorize(root, UserOperation.DEMOTE_USER, admin.id())).thenReturn(new AuthorizedTarget(
                CrmUser.bootstrapRoot(rootId, "Root", "Admin", "root@example.test", NOW), admin));
    }

    @Test void changesRoleRevokesAuthenticationAndEndsEverySession() {
        service.demote(root, admin.id(), "demote-1", new CorrelationId("demote-test"));
        assertThat(admin.role()).isEqualTo(Role.AGENT);
        assertThat(admin.rejectsAuthentication(NOW.minusSeconds(1))).isTrue();
        verify(sessions).terminateAllForUser(admin, SessionTerminationReason.ADMINISTRATIVE);
        verify(audit).append(any(), eq(AuditAction.USER_ROLE_CHANGED), eq(AuditOutcome.SUCCEEDED), eq(rootId), eq(admin.id()), any(), any());
        verifyNoInteractions(clients);
    }

    @Test void remoteFailureLeavesAdminRoleAndSessionsUnchanged() {
        PromotionTransition completed = mock(PromotionTransition.class);
        UUID id = UUID.randomUUID();
        when(completed.id()).thenReturn(id);
        when(completed.status()).thenReturn(PromotionTransitionStatus.COMPLETED);
        when(promotions.findFirstByTargetUserIdOrderByCreatedAtDesc(admin.id())).thenReturn(Optional.of(completed));
        doThrow(new ProblemException(Problem.CLIENT_TRANSITION_UNAVAILABLE)).when(clients).releaseCompletedTransition(id, admin.id());
        assertThatThrownBy(() -> service.demote(root, admin.id(), "demote-2", new CorrelationId("demote-test"))).isInstanceOf(ProblemException.class);
        assertThat(admin.role()).isEqualTo(Role.ADMIN);
        verifyNoInteractions(sessions, audit);
    }

    @Test void releasesCompletedGuardBeforeChangingRole() {
        PromotionTransition completed = mock(PromotionTransition.class);
        UUID id = UUID.randomUUID();
        when(completed.id()).thenReturn(id);
        when(completed.status()).thenReturn(PromotionTransitionStatus.COMPLETED);
        when(promotions.findFirstByTargetUserIdOrderByCreatedAtDesc(admin.id())).thenReturn(Optional.of(completed));
        doAnswer(call -> { assertThat(admin.role()).isEqualTo(Role.ADMIN); return null; }).when(clients).releaseCompletedTransition(id, admin.id());
        service.demote(root, admin.id(), "demote-3", new CorrelationId("demote-test"));
        assertThat(admin.role()).isEqualTo(Role.AGENT);
    }

    @Test void repeatedRequestDoesNotDemoteAgainAfterRepromotion() {
        var saved = mock(AuditOutbox.class);
        when(saved.actorUserId()).thenReturn(rootId);
        when(saved.targetUserId()).thenReturn(admin.id());
        when(receipts.findByIdempotencyKey(anyString())).thenReturn(Optional.of(saved));
        service.demote(root, admin.id(), "demote-4", new CorrelationId("demote-test"));
        assertThat(admin.role()).isEqualTo(Role.ADMIN);
        verifyNoInteractions(clients, sessions, audit);
    }
}
