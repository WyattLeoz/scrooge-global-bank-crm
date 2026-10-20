package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Lost-TOTP recovery through HTTP and real PostgreSQL: starting recovery atomically blocks every
 * established CRM session, records the administrator attestation and generated reference and queues Cognito
 * token deletion; provider-verified completion removes the block without re-enabling a disabled
 * user. JWT decoding and the identity provider are fakes, so Cognito protocol evidence remains
 * UM-026 work.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureMockMvc
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class})
@MockitoBean(types = JwtDecoder.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class MfaRecoveryApiIT {

    private static final String START_PATH = "/api/v1/users/";
    private static final String COMPLETE_PATH = "/api/v1/me/mfa-recovery-completions";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AuditOutboxRepository audits;
    private final IdentityCommandOutboxRepository commands;
    private final IdentityCommandDispatchService dispatch;
    private final InMemoryIdentityProvider provider;
    private final AuthorizationCheckService checks;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    MfaRecoveryApiIT(MockMvcTester mvc, JwtDecoder jwtDecoder, CrmUserRepository users,
            CrmSessionRepository sessions, AuditOutboxRepository audits,
            IdentityCommandOutboxRepository commands, IdentityCommandDispatchService dispatch,
            InMemoryIdentityProvider provider, AuthorizationCheckService checks, AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.sessions = sessions;
        this.audits = audits;
        this.commands = commands;
        this.dispatch = dispatch;
        this.provider = provider;
        this.checks = checks;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void resetFakes() {
        commands.deleteAll();
        provider.clear();
        clock.reset(START);
    }

    private CrmUser user(Role role, AccountStatus status) {
        UUID id = UUID.randomUUID();
        CrmUser user = transactions.execute(transaction -> {
            CrmUser created = role == Role.ROOT_ADMIN
                    ? CrmUser.bootstrapRoot(id, "Root", "Admin", "root-" + id + "@example.test",
                            START.minus(Duration.ofDays(1)))
                    : CrmUser.invite(id, "Ada", "Lovelace", "mfa-" + id + "@example.test", role,
                            START.minus(Duration.ofDays(1)));
            created.activate("subject-" + id, START.minus(Duration.ofHours(23)));
            if (status == AccountStatus.DISABLED) {
                created.disable(START.minus(Duration.ofMinutes(1)));
            }
            return users.save(created);
        });
        provider.holdProfile(user.id(), user.cognitoSub()).completePasswordSetup();
        return user;
    }

    private String bearerFor(CrmUser user, Instant authenticatedAt) {
        String token = "token-" + UUID.randomUUID();
        when(jwtDecoder.decode(token)).thenReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .issuedAt(clock.instant())
                .expiresAt(clock.instant().plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", "test-human-client")
                .subject(user.cognitoSub())
                .claim("origin_jti", "family-" + UUID.randomUUID())
                .claim("auth_time", authenticatedAt.getEpochSecond())
                .build());
        return "Bearer " + token;
    }

    private SessionIdentity signIn(CrmUser user) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(),
                clock.instant().minusSeconds(60));
        assertThat(checks.check(identity, SessionActivity.none(), CorrelationId.fresh()).granted()).isTrue();
        return identity;
    }

    private CrmUser reloaded(CrmUser user) {
        return users.findById(user.id()).orElseThrow();
    }

    private List<CrmSession> sessionsFor(CrmUser user) {
        return sessions.findAll().stream().filter(session -> session.userId().equals(user.id())).toList();
    }

    private List<AuditOutbox> auditsFor(CrmUser user, AuditAction action) {
        return audits.findAll().stream()
                .filter(audit -> audit.targetUserId().equals(user.id()) && audit.action() == action)
                .toList();
    }

    private List<IdentityCommandOutbox> commandsFor(CrmUser user) {
        return commands.findAll().stream().filter(command -> command.userId().equals(user.id())).toList();
    }

    private String start(CrmUser admin, CrmUser target, String key) throws Exception {
        return mvc.post().uri(START_PATH + target.id() + "/mfa-recoveries")
                .header(HttpHeaders.AUTHORIZATION, bearerFor(admin, clock.instant().minusSeconds(60)))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityVerified\":true}")
                .exchange()
                .getResponse().getContentAsString();
    }

    @Test
    void startingRecoveryPersistsTheBlockTerminatesEverySessionAuditsAndDispatchesTokenDeletion() throws Exception {
        CrmUser admin = user(Role.ADMIN, AccountStatus.ACTIVE);
        CrmUser agent = user(Role.AGENT, AccountStatus.ACTIVE);
        SessionIdentity laptop = signIn(agent);
        SessionIdentity desktop = signIn(agent);

        String key = "recover-" + UUID.randomUUID();
        String response = start(admin, agent, key);
        String reference = commandsFor(agent).getFirst().id().toString();
        assertThat(response).contains("recoveryReference", reference);
        CrmUser firstAttempt = reloaded(agent);
        clock.advance(Duration.ofSeconds(2));
        assertThat(start(admin, agent, key)).isEqualTo(response);
        assertThat(reloaded(agent).credentialTransitionId()).isEqualTo(firstAttempt.credentialTransitionId());
        assertThat(reloaded(agent).credentialTransitionStartedAt()).isEqualTo(firstAttempt.credentialTransitionStartedAt());

        String staleBearer = bearerFor(agent, clock.instant().minusSeconds(60));
        assertThat(mvc.get().uri("/api/v1/me/mfa-recovery-status")
                .header(HttpHeaders.AUTHORIZATION, staleBearer).exchange())
                .hasStatus(200).bodyJson().extractingPath("$.required").isEqualTo(true);
        assertThat(mvc.get().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, staleBearer).exchange()).hasStatus(401);
        assertThat(mvc.post().uri(COMPLETE_PATH).header(HttpHeaders.AUTHORIZATION, bearerFor(agent, clock.instant()))
                .exchange()).hasStatus(409);
        assertThat(mvc.get().uri("/api/v1/me/mfa-recovery-status").exchange()).hasStatus(401);
        assertThat(mvc.get().uri("/api/v1/me/mfa-recovery-status/")
                .header(HttpHeaders.AUTHORIZATION, staleBearer).exchange()).hasStatus(401);

        CrmUser recovering = reloaded(agent);
        assertThat(recovering.credentialTransitionType()).isEqualTo(CredentialTransitionType.MFA_RECOVERY);
        assertThat(sessionsFor(agent)).extracting(CrmSession::terminationReason)
                .containsExactlyInAnyOrder(SessionTerminationReason.MFA_RECOVERED, SessionTerminationReason.MFA_RECOVERED);
        assertThat(checks.check(laptop, SessionActivity.none(), CorrelationId.fresh()).granted()).isFalse();
        assertThat(checks.check(desktop, SessionActivity.none(), CorrelationId.fresh()).granted()).isFalse();
        assertThat(auditsFor(agent, AuditAction.MFA_RECOVERY_STARTED)).singleElement().satisfies(audit -> {
            assertThat(audit.actorUserId()).isEqualTo(admin.id());
            assertThat(audit.asEvent().payload().json()).contains(reference);
        });
        assertThat(commandsFor(agent)).singleElement().satisfies(command ->
                assertThat(command.commandType()).isEqualTo(IdentityCommandType.RESET_MFA));

        dispatch.dispatchBatch();

        assertThat(provider.callsFor(agent.id())).containsExactly(Operation.DELETE_SOFTWARE_TOKEN);
        assertThat(commandsFor(agent)).extracting(IdentityCommandOutbox::status)
                .containsExactly(IdentityCommandStatus.COMPLETED);
    }

    @Test
    void verifiedCompletionClearsTheRecoveryBlockButDoesNotReEnableADisabledUser() throws Exception {
        CrmUser root = user(Role.ROOT_ADMIN, AccountStatus.ACTIVE);
        CrmUser disabledAdmin = user(Role.ADMIN, AccountStatus.DISABLED);

        start(root, disabledAdmin, "recover-" + UUID.randomUUID());
        dispatch.dispatchBatch();
        clock.advance(Duration.ofMinutes(1));
        assertThat(mvc.get().uri("/api/v1/me/mfa-recovery-status")
                .header(HttpHeaders.AUTHORIZATION, bearerFor(disabledAdmin, clock.instant())).exchange())
                .hasStatus(200).bodyJson().extractingPath("$.required").isEqualTo(false);
        provider.profile(disabledAdmin.id()).orElseThrow().verifyTotp();

        assertThat(mvc.post().uri(COMPLETE_PATH)
                .header(HttpHeaders.AUTHORIZATION, bearerFor(disabledAdmin, clock.instant()))
                .exchange()).hasStatus(204);

        CrmUser completed = reloaded(disabledAdmin);
        assertThat(completed.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(completed.credentialTransitionId()).isNull();
        assertThat(auditsFor(disabledAdmin, AuditAction.MFA_RECOVERY_COMPLETED)).singleElement()
                .satisfies(audit -> assertThat(audit.actorUserId()).isEqualTo(disabledAdmin.id()));
    }
}
