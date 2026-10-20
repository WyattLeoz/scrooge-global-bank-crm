package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionService;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransition;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransitionRepository;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransitionStatus;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Proves the handover remains durable in PostgreSQL until Client Service reports zero assignments. */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import({AuditDispatchTestConfiguration.class, PromotionTransitionTestConfiguration.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
class PromotionTransitionIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.scrooge.crm.usermanagement.domain.audit.AuditAppendService auditAppend;

    private final PromotionService promotions;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final PromotionTransitionRepository transitions;
    private final AuditOutboxRepository audit;
    private final PromotionTransitionTestConfiguration.RecordingClientTransitionPort clientTransitions;
    private final TransactionTemplate transactions;

    PromotionTransitionIT(PromotionService promotions, CrmUserRepository users, CrmSessionRepository sessions,
            PromotionTransitionRepository transitions, AuditOutboxRepository audit,
            PromotionTransitionTestConfiguration.RecordingClientTransitionPort clientTransitions,
            PlatformTransactionManager transactionManager) {
        this.promotions = promotions;
        this.users = users;
        this.sessions = sessions;
        this.transitions = transitions;
        this.audit = audit;
        this.clientTransitions = clientTransitions;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void promotionStaysBlockedUntilTheClientAssignmentCountIsZeroThenCommitsRoleAndAuditEvidence() {
        Scenario scenario = scenario();
        UUID agentId = scenario.agentId();
        Actor root = scenario.root();

        PromotionTransition started = promotions.start(root, agentId, "promotion-" + agentId, new CorrelationId("promotion-1"));

        assertThat(started.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.AGENT);
        clientTransitions.report(started.id(), 0);
        assertThat(promotions.current(root, agentId)).get().extracting(PromotionTransition::id).isEqualTo(started.id());
        promotions.refresh(root, agentId, started.id());

        PromotionTransition completed = promotions.complete(root, agentId, started.id(), new CorrelationId("promotion-2"));

        assertThat(completed.status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(transitions.findById(started.id()).orElseThrow().status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.ADMIN);
        // Completion must not release the remote block: the former Agent is now an Admin.
        assertThat(clientTransitions.findTransition(started.id(), agentId).blockActive()).isTrue();
        assertThat(audit.findAll()).extracting(row -> row.action())
                .contains(AuditAction.USER_PROMOTION_STARTED, AuditAction.USER_ROLE_CHANGED);
    }

    @Test
    void ownershipTransferClearsTheBlockAndLetsThePromotionComplete() {
        Scenario scenario = scenario();
        UUID agentId = scenario.agentId();
        UUID receiverId = scenario.receiverId();
        Actor root = scenario.root();

        PromotionTransition started = promotions.start(root, agentId, "promotion-transfer-" + agentId, new CorrelationId("transfer-1"));
        assertThat(started.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
        assertThat(started.remainingAssignmentCount()).isEqualTo(1);

        PromotionService.ClientTransferOutcome outcome =
                promotions.transferClients(root, agentId, started.id(), receiverId, new CorrelationId("transfer-2"));

        assertThat(outcome.transferredCount()).isEqualTo(1);
        assertThat(outcome.transition().status()).isEqualTo(PromotionTransitionStatus.READY);
        assertThat(outcome.transition().remainingAssignmentCount()).isZero();
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.AGENT);

        PromotionTransition completed = promotions.complete(root, agentId, started.id(), new CorrelationId("transfer-3"));

        assertThat(completed.status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.ADMIN);
        assertThat(audit.findAll()).extracting(row -> row.action())
                .contains(AuditAction.USER_PROMOTION_STARTED, AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED,
                        AuditAction.USER_ROLE_CHANGED);
    }
    @Test
    void lostTransferResponseRecoversTheOriginalCountAndAuditFromPersistedIntent() {
        Scenario scenario = scenario();
        Actor root = scenario.root();
        UUID agent = scenario.agentId();
        PromotionTransition started = promotions.start(root, agent, "lost-" + agent, new CorrelationId("start-lost"));
        clientTransitions.loseNextTransferResponse(started.id());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> promotions.transferClients(root, agent, started.id(),
                scenario.receiverId(), new CorrelationId("original-transfer")))
                .isInstanceOf(com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException.class);
        assertThat(transitions.findById(started.id()).orElseThrow().status()).isEqualTo(PromotionTransitionStatus.TRANSFERRING);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> promotions.cancel(root, agent, started.id(), CorrelationId.fresh()))
                .isInstanceOf(com.scrooge.crm.usermanagement.domain.promotion.PromotionConflictException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> promotions.complete(root, agent, started.id(), CorrelationId.fresh()))
                .isInstanceOf(com.scrooge.crm.usermanagement.domain.promotion.PromotionConflictException.class);

        PromotionTransition recovered = promotions.refresh(root, agent, started.id());
        assertThat(recovered.status()).isEqualTo(PromotionTransitionStatus.READY);
        assertThat(recovered.transferredCount()).isEqualTo(1);
        promotions.transferClients(root, agent, started.id(), scenario.receiverId(), CorrelationId.fresh());
        var evidence = audit.findAll().stream().filter(row -> row.action() == AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED
                && row.targetUserId().equals(agent)).toList();
        assertThat(evidence).hasSize(1);
        assertThat(evidence.getFirst().correlationId()).isEqualTo("original-transfer");
        assertThat(evidence.getFirst().actorUserId()).isEqualTo(root.userId());
    }

    @Test
    void transferReservationRejectsConcurrentCancellationWithoutBlockingAuthorizationCallbacks() throws Exception {
        Scenario scenario = scenario();
        Actor root = scenario.root();
        UUID agent = scenario.agentId();
        PromotionTransition started = promotions.start(root, agent, "race-" + agent, CorrelationId.fresh());
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        clientTransitions.beforeTransfer(started.id(), () -> {
            entered.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("transfer release timed out");
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
        });
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var transfer = executor.submit(() -> promotions.transferClients(root, agent, started.id(), scenario.receiverId(), CorrelationId.fresh()));
            try {
                assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var cancel = executor.submit(() -> promotions.cancel(root, agent, started.id(), CorrelationId.fresh()));
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> cancel.get(2, java.util.concurrent.TimeUnit.SECONDS))
                        .hasCauseInstanceOf(com.scrooge.crm.usermanagement.domain.promotion.PromotionConflictException.class);
                // CM callbacks must still acquire UM user/session locks during a remote transfer.
                executor.submit(() -> transactions.executeWithoutResult(status -> {
                    users.findAllByIdForUpdate(java.util.List.of(root.userId()));
                    sessions.findByOriginJtiForUpdate(root.session().originJti());
                })).get(2, java.util.concurrent.TimeUnit.SECONDS);
                release.countDown();
                assertThat(transfer.get(5, java.util.concurrent.TimeUnit.SECONDS).transferredCount()).isEqualTo(1);
                assertThat(promotions.cancel(root, agent, started.id(), CorrelationId.fresh()).status()).isEqualTo(PromotionTransitionStatus.CANCELLED);
            } finally { release.countDown(); }
        }
    }

    @Test
    void auditFailureAfterTheRemoteCommitIsRepairedByRefresh() {
        Scenario scenario = scenario();
        Actor root = scenario.root();
        UUID agent = scenario.agentId();
        PromotionTransition started = promotions.start(root, agent, "audit-failure-" + agent, CorrelationId.fresh());
        com.scrooge.crm.usermanagement.domain.audit.AuditAppendService target =
                org.springframework.test.util.AopTestUtils.getUltimateTargetObject(auditAppend);
        org.mockito.Mockito.doThrow(new IllegalStateException("audit unavailable")).doCallRealMethod()
                .when(target).append(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> promotions.transferClients(root, agent, started.id(),
                scenario.receiverId(), new CorrelationId("audit-recovery"))).hasMessage("audit unavailable");
        assertThat(transitions.findById(started.id()).orElseThrow().status()).isEqualTo(PromotionTransitionStatus.TRANSFERRING);
        assertThat(promotions.refresh(root, agent, started.id()).status()).isEqualTo(PromotionTransitionStatus.READY);
        assertThat(audit.findAll().stream().filter(row -> row.targetUserId().equals(agent)
                && row.action() == AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED).toList()).hasSize(1);
    }

    private Scenario scenario() {
        return transactions.execute(status -> {
            CrmUser root = users.findAll().stream().filter(user -> user.role() == Role.ROOT_ADMIN).findFirst().orElse(null);
            if (root == null) {
                UUID id = UUID.randomUUID();
                root = CrmUser.bootstrapRoot(id, "Root", "Admin", "root-" + id + "@example.test", START);
                root.activate("root-sub-" + id, START);
                users.save(root);
                sessions.save(CrmSession.open(UUID.randomUUID(), id,
                        new SessionIdentity(root.cognitoSub(), "root-family-" + id, START), START));
            }
            UUID agentId = UUID.randomUUID();
            UUID receiverId = UUID.randomUUID();
            for (UUID id : java.util.List.of(agentId, receiverId)) {
                CrmUser user = CrmUser.invite(id, "Agent", "Test", "agent-" + id + "@example.test", Role.AGENT, START.minus(Duration.ofDays(1)));
                user.activate("sub-" + id, START.minus(Duration.ofHours(1)));
                users.save(user);
            }
            return new Scenario(new Actor(root.id(), Role.ROOT_ADMIN,
                    new SessionIdentity(root.cognitoSub(), "root-family-" + root.id(), START)), agentId, receiverId);
        });
    }

    private record Scenario(Actor root, UUID agentId, UUID receiverId) {}

}
