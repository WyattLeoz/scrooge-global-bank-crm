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
        UUID rootId = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        SessionIdentity rootSession = new SessionIdentity("root-sub-" + rootId, "root-family-" + rootId, START);
        transactions.executeWithoutResult(status -> {
            CrmUser root = CrmUser.bootstrapRoot(rootId, "Root", "Admin", "root-" + rootId + "@example.test", START);
            root.activate(rootSession.subject(), START);
            users.save(root);
            CrmUser agent = CrmUser.invite(agentId, "Ada", "Lovelace", "agent-" + agentId + "@example.test", Role.AGENT,
                    START.minus(Duration.ofDays(1)));
            agent.activate("agent-sub-" + agentId, START.minus(Duration.ofHours(1)));
            users.save(agent);
            sessions.save(CrmSession.open(UUID.randomUUID(), rootId, rootSession, START));
        });
        assertThat(users.findById(rootId).orElseThrow().status()).isEqualTo(AccountStatus.ACTIVE);
        Actor root = new Actor(rootId, Role.ROOT_ADMIN, rootSession);

        PromotionTransition started = promotions.start(root, agentId, "promotion-" + agentId, new CorrelationId("promotion-1"));

        assertThat(started.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.AGENT);
        clientTransitions.report(started.id(), 0);

        PromotionTransition completed = promotions.complete(root, agentId, started.id(), new CorrelationId("promotion-2"));

        assertThat(completed.status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(transitions.findById(started.id()).orElseThrow().status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(users.findById(agentId).orElseThrow().role()).isEqualTo(Role.ADMIN);
        assertThat(audit.findAll()).extracting(row -> row.action())
                .contains(AuditAction.USER_PROMOTION_STARTED, AuditAction.USER_ROLE_CHANGED);
    }
}
