package com.scrooge.crm.usermanagement.domain.promotion;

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
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferResult;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException;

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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
    private final UserDirectoryService directory = mock(UserDirectoryService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final PromotionService promotions = new PromotionService(authorization, transitions, clientTransitions,
            directory, audit, transactionManager, Clock.fixed(NOW, ZoneOffset.UTC));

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
        AtomicReference<PromotionTransition> persisted = new AtomicReference<>();
        when(transitions.save(any(PromotionTransition.class))).thenAnswer(invocation -> {
            PromotionTransition created = invocation.getArgument(0);
            persisted.set(created);
            return created;
        });
        when(transitions.findByIdForUpdate(any(UUID.class))).thenAnswer(invocation -> Optional.of(persisted.get()));
        when(clientTransitions.blockAssignments(any(UUID.class), eq(agent.id())))
                .thenThrow(new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE"));

        assertThatThrownBy(() -> promotions.start(actor, agent.id(), "promotion-1", CORRELATION))
                .isInstanceOf(ClientTransitionUnavailableException.class);

        assertThat(persisted.get().status()).isEqualTo(PromotionTransitionStatus.PENDING);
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
                .isInstanceOf(PromotionConflictException.class)
                .hasMessage("Promotion state does not allow this action");

        verifyNoInteractions(clientTransitions, audit);
    }

    @Test
    void transferMovesTheRemainingClientsAndRecordsTheFreshBlock() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        CrmUser receiver = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-5", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 1, NOW);
        when(authorization.authorize(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(directory.view(actor, receiver.id())).thenReturn(receiver);
        when(clientTransitions.transferAssignments(eq(transition.id()), eq(agent.id()), eq(receiver.id()), any(UUID.class), eq(CORRELATION)))
                .thenReturn(new ClientTransferResult(new ClientTransitionState(true, 0), 3));

        PromotionService.ClientTransferOutcome outcome =
                promotions.transferClients(actor, agent.id(), transition.id(), receiver.id(), CORRELATION);

        assertThat(outcome.transferredCount()).isEqualTo(3);
        assertThat(outcome.transition().status()).isEqualTo(PromotionTransitionStatus.READY);
        assertThat(outcome.transition().remainingAssignmentCount()).isZero();
        verify(clientTransitions).transferAssignments(eq(transition.id()), eq(agent.id()), eq(receiver.id()), any(UUID.class), eq(CORRELATION));
        verify(audit).append(eq(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED,
                transition.id().toString())), eq(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED), eq(AuditOutcome.SUCCEEDED),
                eq(root.id()), eq(agent.id()), eq(CORRELATION), any(AuditPayload.class));
    }

    @Test
    void anIneligibleReceiverIsRefusedBeforeTheClientServiceIsCalled() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-6", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 1, NOW);
        when(authorization.authorize(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(directory.view(actor, root.id())).thenReturn(root);

        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), agent.id(), CORRELATION))
                .isInstanceOf(IneligibleTransferTargetException.class);
        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), root.id(), CORRELATION))
                .isInstanceOf(IneligibleTransferTargetException.class);

        verifyNoInteractions(clientTransitions, audit);
        assertThat(transition.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
    }

    @Test
    void aDependencyFailureDuringTransferLeavesTheTransitionSafeForRetry() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        CrmUser receiver = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-7", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 1, NOW);
        when(authorization.authorize(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(directory.view(actor, receiver.id())).thenReturn(receiver);
        when(clientTransitions.transferAssignments(eq(transition.id()), eq(agent.id()), eq(receiver.id()), any(UUID.class), eq(CORRELATION)))
                .thenThrow(new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE"));

        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), receiver.id(), CORRELATION))
                .isInstanceOf(ClientTransitionUnavailableException.class);

        assertThat(transition.status()).isEqualTo(PromotionTransitionStatus.TRANSFERRING);
        assertThat(transition.remainingAssignmentCount()).isEqualTo(1);
        assertThat(transition.transferTargetAgentId()).isEqualTo(receiver.id());
        assertThatThrownBy(() -> promotions.cancel(actor, agent.id(), transition.id(), CORRELATION))
                .isInstanceOf(PromotionConflictException.class);
        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), root.id(), CORRELATION))
                .isInstanceOf(PromotionConflictException.class);
        verifyNoInteractions(audit);

        // CM committed before the response was lost. Its durable receipt returns the original result.
        org.mockito.Mockito.doReturn(new ClientTransferResult(new ClientTransitionState(true, 0), 1))
                .when(clientTransitions).transferAssignments(eq(transition.id()), eq(agent.id()), eq(receiver.id()), any(UUID.class), eq(CORRELATION));
        when(authorization.authorize(actor, UserOperation.START_PROMOTION, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        PromotionTransition recovered = promotions.refresh(actor, agent.id(), transition.id());
        assertThat(recovered.status()).isEqualTo(PromotionTransitionStatus.READY);
        assertThat(recovered.transferredCount()).isEqualTo(1);
        verify(audit).append(eq(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED,
                transition.id().toString())), eq(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED), eq(AuditOutcome.SUCCEEDED),
                eq(root.id()), eq(agent.id()), eq(CORRELATION), any(AuditPayload.class));
    }

    @Test
    void transferIsRefusedOnceCompletionHasStarted() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        CrmUser receiver = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-8", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 0, NOW);
        transition.beginCompletion(NOW);
        when(authorization.authorize(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS, agent.id()))
                .thenReturn(new AuthorizedTarget(root, agent));
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(directory.view(actor, receiver.id())).thenReturn(receiver);

        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), receiver.id(), CORRELATION))
                .isInstanceOf(PromotionConflictException.class);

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

    @Test
    void aDefinitiveRemoteRefusalReleasesTheTransferReservation() {
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser agent = active(Role.AGENT);
        CrmUser receiver = active(Role.AGENT);
        Actor actor = actor(root);
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "refusal", agent.id(), root.id(), NOW);
        transition.recordBlock(true, 1, NOW);
        when(transitions.findByIdForUpdate(transition.id())).thenReturn(Optional.of(transition));
        when(directory.view(actor, receiver.id())).thenReturn(receiver);
        when(clientTransitions.transferAssignments(eq(transition.id()), eq(agent.id()), eq(receiver.id()), any(UUID.class), eq(CORRELATION)))
                .thenThrow(new com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferRejectedException());
        assertThatThrownBy(() -> promotions.transferClients(actor, agent.id(), transition.id(), receiver.id(), CORRELATION))
                .isInstanceOf(ClientTransitionUnavailableException.class);
        assertThat(transition.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
        assertThat(transition.transferTargetAgentId()).isNull();
        transition.beginCancellation(NOW);
        verifyNoInteractions(audit);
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
