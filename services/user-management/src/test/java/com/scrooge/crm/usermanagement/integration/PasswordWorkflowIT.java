package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.credential.AdminPasswordResetService;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.credential.PasswordChangeService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Password safety workflows against PostgreSQL; the provider is deliberately mocked. */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class PasswordWorkflowIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @MockitoBean
    private IdentityProviderPort provider;

    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AuditOutboxRepository audits;
    private final IdentityCommandOutboxRepository commands;
    private final AuthorizationCheckService checks;
    private final PasswordChangeService passwords;
    private final AdminPasswordResetService adminResets;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    PasswordWorkflowIT(CrmUserRepository users, CrmSessionRepository sessions, AuditOutboxRepository audits,
            IdentityCommandOutboxRepository commands, AuthorizationCheckService checks, PasswordChangeService passwords,
            AdminPasswordResetService adminResets, AdvancingClock clock, PlatformTransactionManager transactionManager) {
        this.users = users;
        this.sessions = sessions;
        this.audits = audits;
        this.commands = commands;
        this.checks = checks;
        this.passwords = passwords;
        this.adminResets = adminResets;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void resetClock() {
        clock.reset(START);
    }

    @Test
    void uncertainPasswordChangePersistsTheBlockUntilFreshAuthenticationReconcilesIt() {
        CrmUser user = active(Role.AGENT);
        SessionIdentity original = establishSession(user, START.minusSeconds(60));
        when(provider.setPermanentPassword(user.id(), "replacement-password"))
                .thenReturn(CredentialOperationResult.transientFailure("PROVIDER_UNAVAILABLE"));

        assertThatThrownBy(() -> passwords.change(original, "replacement-password", CorrelationId.fresh()))
                .isInstanceOf(IdentityProviderUnavailableException.class);

        CrmUser blocked = users.findById(user.id()).orElseThrow();
        assertThat(blocked.credentialTransitionId()).isNotNull();
        assertThat(checks.check(original, SessionActivity.none(), CorrelationId.fresh()).granted()).isFalse();

        clock.advance(Duration.ofMinutes(1));
        passwords.completePendingTransition(
                new SessionIdentity(user.cognitoSub(), "fresh-family", clock.instant()), CorrelationId.fresh());

        assertThat(users.findById(user.id()).orElseThrow().credentialTransitionId()).isNull();
        assertThat(sessions.findAll().stream().filter(session -> session.userId().equals(user.id()))
                .map(CrmSession::terminationReason)).allMatch(reason -> reason != null);
    }

    @Test
    void adminCannotResetAnotherAdminAndCreatesNoCommandOrSuccessAudit() {
        CrmUser actor = active(Role.ADMIN);
        CrmUser target = active(Role.ADMIN);

        assertThatThrownBy(() -> adminResets.initiate(new Actor(actor.id(), actor.role(),
                establishSession(actor, START.minusSeconds(60))), target.id(), "reset-" + UUID.randomUUID(), CorrelationId.fresh()))
                .isInstanceOf(OperationNotPermittedException.class);

        assertThat(commands.findAll().stream().noneMatch(command -> command.userId().equals(target.id())
                && command.commandType() == IdentityCommandType.RESET_PASSWORD)).isTrue();
        assertThat(audits.findAll().stream().noneMatch(audit -> audit.targetUserId().equals(target.id())
                && audit.action() == AuditAction.PASSWORD_RESET_REQUESTED)).isTrue();
    }

    private CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", role, START.minus(Duration.ofDays(1)));
            user.activate("subject-" + id, START.minus(Duration.ofHours(1)));
            return users.save(user);
        });
    }

    private SessionIdentity establishSession(CrmUser user, Instant authenticatedAt) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), authenticatedAt);
        AuthorizationDecision decision = checks.check(identity, SessionActivity.none(), CorrelationId.fresh());
        assertThat(decision.granted()).isTrue();
        return identity;
    }
}
