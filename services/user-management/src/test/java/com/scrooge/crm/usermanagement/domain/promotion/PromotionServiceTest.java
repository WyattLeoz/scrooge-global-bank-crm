package com.scrooge.crm.usermanagement.domain.promotion;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.clienttransition.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Proves the service preserves the local Agent role while coordinating the external assignment block. */
class PromotionServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-16T08:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");

    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final PromotionTransitionRepository transitions = mock(PromotionTransitionRepository.class);
    private final ClientTransitionPort clientTransitions = mock(ClientTransitionPort.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final PromotionService promotions = new PromotionService(authorization, transitions, clientTransitions, audit,
            transactionManager, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void transactionsSucceed() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void unavailableClientServiceLeavesThePersistedTransitionAndAgentRoleSafeForRetry() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = actor(root);
        when(authorization.authorize(actor, UserOperation.START_PROMOTION, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdempotencyKey("promotion-1")).thenReturn(Optional.empty());
        when(transitions.save(any(PromotionTransition.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(clientTransitions.blockAssignments(any(UUID.class), eq(agent.id())))
                .thenThrow(new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE"));

        assertThatThrownBy(() -> promotions.start(actor, agent.id(), "promotion-1", CORRELATION))
                .isInstanceOf(ClientTransitionUnavailableException.class);

        assertThat(agent.role()).isEqualTo(Role.AGENT);
        verify(transitions).save(any(PromotionTransition.class));
        verify(audit).append(eq(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_STARTED, "promotion-1")),
                eq(AuditAction.USER_PROMOTION_STARTED), eq(AuditOutcome.SUCCEEDED), eq(root.id()), eq(agent.id()),
                eq(CORRELATION), any(AuditPayload.class));
    }

    @Test
    void cancellationCallsClientServiceBeforeRecordingItsLocalAuditEvidence() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-2", agent.id(), root.id(), NOW);
        when(authorization.authorize(actor, UserOperation.CANCEL_PROMOTION, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));

        PromotionTransition result = promotions.cancel(actor, agent.id(), transition.id(), CORRELATION);

        assertThat(result.status()).isEqualTo(PromotionTransitionStatus.CANCELLED);
        assertThat(agent.role()).isEqualTo(Role.AGENT);
        verify(clientTransitions).cancelTransition(transition.id(), agent.id());
        verify(audit).append(eq(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_CANCELLED,
                transition.id().toString())), eq(AuditAction.USER_PROMOTION_CANCELLED), eq(AuditOutcome.SUCCEEDED),
                eq(root.id()), eq(agent.id()), eq(CORRELATION), any(AuditPayload.class));
    }

    @Test
    void completedTransitionsCannotBeCancelledAndNeverReachClientService() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-3", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 0, NOW);
        transition.complete(NOW);
        when(authorization.authorize(actor, UserOperation.CANCEL_PROMOTION, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));

        assertThatThrownBy(() -> promotions.cancel(actor, agent.id(), transition.id(), CORRELATION))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("completed promotion cannot be cancelled");

        verifyNoInteractions(clientTransitions, audit);
    }

    @Test
    void completedPromotionReplayRechecksRootAuthorityWithoutCallingClientServiceAgain() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        agent.promoteToAdmin(NOW);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-4", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 0, NOW);
        transition.complete(NOW);
        when(transitions.findById(transition.id())).thenReturn(Optional.of(transition));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(authorization.authorize(actor, UserOperation.COMPLETE_PROMOTION_REPLAY, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));

        PromotionTransition result = promotions.complete(actor, agent.id(), transition.id(), CORRELATION);

        assertThat(result).isSameAs(transition);
        assertThat(agent.role()).isEqualTo(Role.ADMIN);
        verifyNoInteractions(clientTransitions, audit);
    }

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        if (role == Role.ROOT_ADMIN) {
            return CrmUser.bootstrapRoot(id, "Ada", "Lovelace", id + "@example.test", NOW.minusSeconds(3600));
        }
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", role, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(60));
        return user;
    }

    private static Actor actor(CrmUser user) {
        String subject = user.cognitoSub() == null ? "root-sub-" + user.id() : user.cognitoSub();
        return new Actor(user.id(), user.role(), new SessionIdentity(subject, "family-" + user.id(), NOW.minusSeconds(30)));
    }
}
