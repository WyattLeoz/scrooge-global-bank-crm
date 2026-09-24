package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** PostgreSQL proof that a logout cannot touch another independently authenticated family. */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class LogoutServiceIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant AUTH_TIME = START.minusSeconds(60);

    private final AuthorizationCheckService checks;
    private final LogoutService logout;
    private final CrmSessionRepository sessions;
    private final CrmUserRepository users;
    private final AuditOutboxRepository outbox;
    private final TransactionTemplate transactions;

    LogoutServiceIT(
            AuthorizationCheckService checks,
            LogoutService logout,
            CrmSessionRepository sessions,
            CrmUserRepository users,
            AuditOutboxRepository outbox,
            PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.logout = logout;
        this.sessions = sessions;
        this.users = users;
        this.outbox = outbox;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private CrmUser activeUser() {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT,
                    START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    private static SessionIdentity family(CrmUser user) {
        return new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), AUTH_TIME);
    }

    private void establish(SessionIdentity identity) {
        assertThat(checks.check(identity, SessionActivity.none(), CorrelationId.fresh()).granted()).isTrue();
    }

    private CrmSession session(SessionIdentity identity) {
        return sessions.findByOriginJti(identity.originJti()).orElseThrow();
    }

    private List<AuditOutbox> logoutAudits(CrmUser user) {
        return outbox.findAll().stream()
                .filter(event -> event.action() == AuditAction.LOGOUT_SUCCEEDED)
                .filter(event -> user.id().equals(event.targetUserId()))
                .toList();
    }

    @Test
    void logoutTerminatesOneFamilyLeavesTheOtherUsableAndConvergesOnOneAudit() {
        CrmUser user = activeUser();
        SessionIdentity laptop = family(user);
        SessionIdentity desktop = family(user);
        establish(laptop);
        establish(desktop);

        logout.logout(laptop, new CorrelationId("logout-laptop-1"));
        logout.logout(laptop, new CorrelationId("logout-laptop-2"));

        assertThat(session(laptop).status()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(checks.check(laptop, SessionActivity.none(), CorrelationId.fresh()).denialReason())
                .isEqualTo(DenialReason.SESSION_TERMINATED);
        assertThat(checks.check(desktop, SessionActivity.none(), CorrelationId.fresh()).granted()).isTrue();
        assertThat(session(desktop).status()).isEqualTo(SessionStatus.ACTIVE);
        assertThat(logoutAudits(user)).singleElement().satisfies(event -> {
            assertThat(event.actorUserId()).isEqualTo(user.id());
            assertThat(event.targetUserId()).isEqualTo(user.id());
        });
    }

    @Test
    void logoutAsTheFirstRequestTerminatesThatTokenFamily() {
        CrmUser user = activeUser();
        SessionIdentity unused = family(user);

        logout.logout(unused, new CorrelationId("first-request-logout"));

        assertThat(session(unused).status()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(checks.check(unused, SessionActivity.none(), CorrelationId.fresh()).denialReason())
                .isEqualTo(DenialReason.SESSION_TERMINATED);
        assertThat(logoutAudits(user)).hasSize(1);
    }
}
