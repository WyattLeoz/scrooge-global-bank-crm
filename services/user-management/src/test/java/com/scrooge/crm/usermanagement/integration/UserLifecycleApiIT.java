package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Disable, re-enable and soft deletion through HTTP against real PostgreSQL: the lifecycle permission
 * matrix and root protection, account-wide session termination, the order and dispatch of the provider
 * commands, terminal deletion with its retained email reservation, provider failures that cannot restore
 * access, and races against first-session establishment and a second deletion.
 *
 * <p><b>JWT decoding and the identity provider are fake.</b> Tokens are prepared Cognito-shaped claims and
 * the provider is {@link InMemoryIdentityProvider}, so this is evidence about the transactions, locks,
 * outboxes and session rows - not about Cognito, whose disable, sign-out and fresh-authentication
 * behaviour is UM-026's to evidence.
 *
 * <p>Users accumulate across tests, so assertions name IDs rather than counting rows. Root is a database
 * singleton, created at most once per class.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureMockMvc
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class})
@MockitoBean(types = JwtDecoder.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class UserLifecycleApiIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static CrmUser root;

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AuditOutboxRepository auditOutbox;
    private final IdentityCommandOutboxRepository commandOutbox;
    private final IdentityCommandDispatchService dispatch;
    private final InMemoryIdentityProvider provider;
    private final UserLifecycleService lifecycle;
    private final AuthorizationCheckService checks;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    UserLifecycleApiIT(
            MockMvcTester mvc,
            JwtDecoder jwtDecoder,
            CrmUserRepository users,
            CrmSessionRepository sessions,
            AuditOutboxRepository auditOutbox,
            IdentityCommandOutboxRepository commandOutbox,
            IdentityCommandDispatchService dispatch,
            InMemoryIdentityProvider provider,
            UserLifecycleService lifecycle,
            AuthorizationCheckService checks,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.sessions = sessions;
        this.auditOutbox = auditOutbox;
        this.commandOutbox = commandOutbox;
        this.dispatch = dispatch;
        this.provider = provider;
        this.lifecycle = lifecycle;
        this.checks = checks;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void startClean() {
        commandOutbox.deleteAll();
        provider.clear();
        clock.reset(START);
    }

    /** An onboarded user. Their provider profile exists only where a test holds one. */
    private CrmUser user(Role role) {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = role == Role.ROOT_ADMIN
                    ? CrmUser.bootstrapRoot(id, "Root", "Admin", "root-" + id + "@example.test", START.minus(Duration.ofDays(1)))
                    : CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    private CrmUser agentWithProfile() {
        CrmUser agent = user(Role.AGENT);
        provider.holdProfile(agent.id(), agent.cognitoSub());
        return agent;
    }

    private CrmUser root() {
        if (root == null) {
            root = user(Role.ROOT_ADMIN);
        }
        return root;
    }

    /** A fresh token family authenticated just now by the test clock; its first request establishes the session. */
    private String bearerFor(CrmUser user) {
        String token = "token-" + UUID.randomUUID();
        when(jwtDecoder.decode(token)).thenReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .issuedAt(clock.instant())
                .expiresAt(clock.instant().plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", "test-human-client")
                .subject(user.cognitoSub())
                .claim("origin_jti", "family-" + UUID.randomUUID())
                .claim("auth_time", clock.instant().minusSeconds(60).getEpochSecond())
                .build());
        return "Bearer " + token;
    }

    /** Establishes one more independent session for the user, exactly as their first protected request would. */
    private SessionIdentity signIn(CrmUser user) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), clock.instant().minusSeconds(60));
        assertThat(check(identity).granted()).isTrue();
        return identity;
    }

    private Actor actor(CrmUser user) {
        return new Actor(user.id(), user.role(), signIn(user));
    }

    private AuthorizationDecision check(SessionIdentity identity) {
        return checks.check(identity, SessionActivity.none(), CorrelationId.fresh());
    }

    private MvcTestResult post(String bearer, String path, String idempotencyKey) {
        return mvc.post().uri(path)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .exchange();
    }

    private MvcTestResult disable(String bearer, UUID target, String idempotencyKey) {
        return post(bearer, "/api/v1/users/" + target + "/disable", idempotencyKey);
    }

    private MvcTestResult enable(String bearer, UUID target, String idempotencyKey) {
        return post(bearer, "/api/v1/users/" + target + "/enable", idempotencyKey);
    }

    private MvcTestResult delete(String bearer, UUID target, String idempotencyKey) {
        return mvc.delete().uri("/api/v1/users/" + target)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .exchange();
    }

    private static String freshKey() {
        return "lifecycle-" + UUID.randomUUID();
    }

    private static UUID commandId(MvcTestResult response) throws Exception {
        return UUID.fromString(JsonPath.read(response.getResponse().getContentAsString(), "$.commandId"));
    }

    private AccountStatus statusOf(CrmUser user) {
        return users.findById(user.id()).orElseThrow().status();
    }

    /** In the user's commit order, which is the order the dispatcher applies them. */
    private List<IdentityCommandOutbox> commandsFor(CrmUser user) {
        return commandOutbox.findAll().stream()
                .filter(command -> command.userId().equals(user.id()))
                .sorted(Comparator.comparingLong(IdentityCommandOutbox::userSequence))
                .toList();
    }

    private List<AuditOutbox> auditsFor(CrmUser user, AuditAction action) {
        return auditOutbox.findAll().stream()
                .filter(event -> event.action() == action && user.id().equals(event.targetUserId()))
                .toList();
    }

    /** Per-user ordering releases one command per user per batch, so run enough batches to drain every queue. */
    private void dispatchAll() {
        for (int batch = 0; batch < 6; batch++) {
            dispatch.dispatchBatch();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void onlyAnAdministratorOfTheTargetMayChangeItsStatusAndARefusalLeavesNoTrace() {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser otherAdmin = user(Role.ADMIN);
        CrmUser agentUser = user(Role.AGENT);
        CrmUser agent = user(Role.AGENT);
        String admin = bearerFor(adminUser);
        String agentCaller = bearerFor(agentUser);
        String rootCaller = bearerFor(root());

        // Admins never manage themselves, another Admin or root; Agents manage nobody; nobody manages root.
        assertThat(disable(admin, otherAdmin.id(), freshKey())).as("admin disables admin").hasStatus(403);
        assertThat(delete(admin, otherAdmin.id(), freshKey())).as("admin deletes admin").hasStatus(403);
        assertThat(disable(admin, adminUser.id(), freshKey())).as("admin disables self").hasStatus(403);
        assertThat(disable(admin, root().id(), freshKey())).as("admin disables root").hasStatus(403);
        assertThat(delete(admin, root().id(), freshKey())).as("admin deletes root").hasStatus(403);
        assertThat(disable(rootCaller, root().id(), freshKey())).as("root disables root").hasStatus(403);
        assertThat(delete(rootCaller, root().id(), freshKey())).as("root deletes root").hasStatus(403);
        assertThat(disable(agentCaller, agent.id(), freshKey())).as("agent disables agent").hasStatus(403);
        assertThat(delete(agentCaller, agent.id(), freshKey())).as("agent deletes agent").hasStatus(403);
        assertThat(delete(agentCaller, agentUser.id(), freshKey())).as("agent deletes self").hasStatus(403);

        for (CrmUser untouched : List.of(adminUser, otherAdmin, agentUser, agent, root())) {
            assertThat(statusOf(untouched)).isEqualTo(AccountStatus.ACTIVE);
            // Refused before either outbox record is created.
            assertThat(commandsFor(untouched)).isEmpty();
            for (AuditAction action : List.of(AuditAction.USER_DISABLED, AuditAction.USER_ENABLED, AuditAction.USER_DELETED)) {
                assertThat(auditsFor(untouched, action)).isEmpty();
            }
        }

        assertThat(disable(admin, agent.id(), freshKey())).as("admin disables agent").hasStatus(202);
        assertThat(enable(admin, agent.id(), freshKey())).as("admin enables agent").hasStatus(202);
        assertThat(disable(rootCaller, otherAdmin.id(), freshKey())).as("root disables admin").hasStatus(202);
        assertThat(enable(rootCaller, otherAdmin.id(), freshKey())).as("root enables admin").hasStatus(202);
        assertThat(delete(rootCaller, otherAdmin.id(), freshKey())).as("root deletes admin").hasStatus(202);
        assertThat(delete(admin, agent.id(), freshKey())).as("admin deletes agent").hasStatus(202);
        assertThat(statusOf(otherAdmin)).isEqualTo(AccountStatus.DELETED);
        assertThat(statusOf(agent)).isEqualTo(AccountStatus.DELETED);
    }

    @Test
    void disablingEndsEverySessionOfTheUserAndQueuesSignOutBeforeTheProviderDisable() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser agent = agentWithProfile();
        SessionIdentity laptop = signIn(agent);
        SessionIdentity desktop = signIn(agent);

        MvcTestResult response = disable(bearerFor(adminUser), agent.id(), freshKey());

        assertThat(response).hasStatus(202);
        assertThat(statusOf(agent)).isEqualTo(AccountStatus.DISABLED);
        for (SessionIdentity session : List.of(laptop, desktop)) {
            assertThat(sessions.findByOriginJti(session.originJti()).orElseThrow().terminationReason())
                    .isEqualTo(SessionTerminationReason.ACCOUNT_DISABLED);
            assertThat(check(session).granted()).isFalse();
        }
        assertThat(auditsFor(agent, AuditAction.USER_DISABLED)).singleElement()
                .satisfies(event -> assertThat(event.actorUserId()).isEqualTo(adminUser.id()));
        assertThat(commandsFor(agent)).extracting(IdentityCommandOutbox::commandType)
                .containsExactly(IdentityCommandType.GLOBAL_SIGN_OUT, IdentityCommandType.DISABLE_USER);
        assertThat(commandId(response)).isEqualTo(commandsFor(agent).get(1).id());

        dispatchAll();

        assertThat(provider.callsFor(agent.id())).containsExactly(Operation.SIGN_OUT_EVERYWHERE, Operation.DISABLE_USER);
        assertThat(provider.profile(agent.id()).orElseThrow().enabled()).isFalse();
        assertThat(commandsFor(agent)).extracting(IdentityCommandOutbox::status).containsOnly(IdentityCommandStatus.COMPLETED);
    }

    @Test
    void reEnablingRestoresTheSameIdentityButNoEarlierSessionSoTheUserMustSignInAgain() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser agent = agentWithProfile();
        SessionIdentity beforeDisable = signIn(agent);
        SessionIdentity unusedBeforeDisable = new SessionIdentity(agent.cognitoSub(),
                "family-" + UUID.randomUUID(), clock.instant().minusSeconds(60));
        String admin = bearerFor(adminUser);
        assertThat(disable(admin, agent.id(), freshKey())).hasStatus(202);
        dispatchAll();

        assertThat(enable(admin, agent.id(), freshKey())).hasStatus(202);

        CrmUser reEnabled = users.findById(agent.id()).orElseThrow();
        assertThat(reEnabled.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(reEnabled.cognitoSub()).isEqualTo(agent.cognitoSub());
        assertThat(check(beforeDisable).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);
        assertThat(check(unusedBeforeDisable).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);
        clock.advance(Duration.ofSeconds(1));
        SessionIdentity freshSignIn = new SessionIdentity(agent.cognitoSub(), "family-" + UUID.randomUUID(), clock.instant());
        assertThat(check(freshSignIn).granted()).isTrue();
        assertThat(auditsFor(agent, AuditAction.USER_DISABLED)).hasSize(1);
        assertThat(auditsFor(agent, AuditAction.USER_ENABLED)).singleElement()
                .satisfies(event -> assertThat(event.actorUserId()).isEqualTo(adminUser.id()));

        dispatchAll();

        assertThat(provider.callsFor(agent.id()))
                .containsExactly(Operation.SIGN_OUT_EVERYWHERE, Operation.DISABLE_USER, Operation.ENABLE_USER);
        assertThat(provider.profile(agent.id()).orElseThrow().enabled()).isTrue();
    }

    @Test
    void aDeletedUserIsTerminalHiddenFromReadsAndKeepsItsEmailReserved() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser agent = agentWithProfile();
        SessionIdentity session = signIn(agent);
        String admin = bearerFor(adminUser);
        String key = freshKey();

        MvcTestResult response = delete(admin, agent.id(), key);

        assertThat(response).hasStatus(202);
        CrmUser deleted = users.findById(agent.id()).orElseThrow();
        assertThat(deleted.status()).isEqualTo(AccountStatus.DELETED);
        assertThat(deleted.deletedAt()).isNotNull();
        assertThat(check(session).granted()).isFalse();
        assertThat(mvc.get().uri("/api/v1/users/" + agent.id()).header(HttpHeaders.AUTHORIZATION, admin))
                .hasStatus(404).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_FOUND");

        List<MvcTestResult> mutations = List.of(
                disable(admin, agent.id(), freshKey()),
                enable(admin, agent.id(), freshKey()),
                delete(admin, agent.id(), freshKey()),
                post(admin, "/api/v1/users/" + agent.id() + "/invitation-resends", freshKey()),
                mvc.patch().uri("/api/v1/users/" + agent.id())
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .header("Idempotency-Key", freshKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}")
                        .exchange());
        for (MvcTestResult refused : mutations) {
            assertThat(refused).hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
        }
        assertThat(mvc.post().uri("/api/v1/users")
                .header(HttpHeaders.AUTHORIZATION, admin)
                .header("Idempotency-Key", freshKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"email\":\""
                        + agent.email().toUpperCase(Locale.ROOT) + "\",\"role\":\"AGENT\"}"))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("EMAIL_UNAVAILABLE");

        MvcTestResult replay = delete(admin, agent.id(), key);

        assertThat(replay).hasStatus(202);
        assertThat(commandId(replay)).isEqualTo(commandId(response));
        assertThat(auditsFor(agent, AuditAction.USER_DELETED)).hasSize(1);
        CrmUser afterReplay = users.findById(agent.id()).orElseThrow();
        assertThat(afterReplay.status()).isEqualTo(AccountStatus.DELETED);
        assertThat(afterReplay.deletedAt()).isEqualTo(deleted.deletedAt());

        dispatchAll();

        // Disabled at the provider, never deleted: the profile and its subject mapping remain.
        assertThat(provider.callsFor(agent.id())).containsExactly(Operation.SIGN_OUT_EVERYWHERE, Operation.DISABLE_USER);
        assertThat(provider.profile(agent.id()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void anEnableQueuedBeforeADeletionIsSupersededAndNeverReachesTheProvider() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser agent = agentWithProfile();
        String admin = bearerFor(adminUser);
        assertThat(disable(admin, agent.id(), freshKey())).hasStatus(202);
        dispatchAll();
        MvcTestResult enabled = enable(admin, agent.id(), freshKey());
        assertThat(enabled).hasStatus(202);
        assertThat(delete(admin, agent.id(), freshKey())).hasStatus(202);

        dispatchAll();

        IdentityCommandOutbox superseded = commandOutbox.findById(commandId(enabled)).orElseThrow();
        assertThat(superseded.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(superseded.lastError()).isEqualTo("SUPERSEDED_BY_CRM_STATE");
        assertThat(provider.callsFor(agent.id())).containsExactly(
                Operation.SIGN_OUT_EVERYWHERE, Operation.DISABLE_USER, Operation.SIGN_OUT_EVERYWHERE, Operation.DISABLE_USER);
        assertThat(provider.profile(agent.id()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void aFailingOrMissingProviderProfileNeverRestoresCrmAccess() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser throttled = agentWithProfile();
        CrmUser missing = user(Role.AGENT);
        SessionIdentity throttledSession = signIn(throttled);
        SessionIdentity missingSession = signIn(missing);
        provider.scriptNext(Operation.SIGN_OUT_EVERYWHERE, throttled.id(), IdentityCommandResult.transientFailure("PROVIDER_THROTTLED"));

        assertThat(disable(admin, throttled.id(), freshKey())).hasStatus(202);
        assertThat(delete(admin, missing.id(), freshKey())).hasStatus(202);
        dispatchAll();

        // The throttled sign-out waits out its backoff and holds that user's disable behind it.
        assertThat(commandsFor(throttled)).extracting(IdentityCommandOutbox::status)
                .containsExactly(IdentityCommandStatus.PENDING, IdentityCommandStatus.PENDING);
        // A missing profile is recorded and alerted, never recreated.
        assertThat(commandsFor(missing)).extracting(IdentityCommandOutbox::status)
                .containsExactly(IdentityCommandStatus.FAILED, IdentityCommandStatus.FAILED);
        assertThat(provider.profile(missing.id())).isEmpty();
        assertThat(statusOf(throttled)).isEqualTo(AccountStatus.DISABLED);
        assertThat(statusOf(missing)).isEqualTo(AccountStatus.DELETED);
        assertThat(check(throttledSession).granted()).isFalse();
        assertThat(check(missingSession).granted()).isFalse();

        clock.advance(Duration.ofHours(1));
        dispatchAll();

        assertThat(commandsFor(throttled)).extracting(IdentityCommandOutbox::status).containsOnly(IdentityCommandStatus.COMPLETED);
        assertThat(provider.profile(throttled.id()).orElseThrow().enabled()).isFalse();
        assertThat(statusOf(throttled)).isEqualTo(AccountStatus.DISABLED);
    }

    @Test
    void aDisableRacingTheTargetsFirstRequestNeverLeavesItAnActiveSession() throws Exception {
        Actor admin = actor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        SessionIdentity racing = new SessionIdentity(agent.cognitoSub(), "family-" + UUID.randomUUID(), clock.instant().minusSeconds(60));
        CountDownLatch disabled = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<Void> disabling = CompletableFuture.runAsync(() ->
                    transactions.executeWithoutResult(status -> {
                        lifecycle.disable(admin, agent.id(), freshKey(), CorrelationId.fresh());
                        disabled.countDown();
                        await(commit);
                    }), executor);

            try {
                await(disabled);
                CompletableFuture<AuthorizationDecision> firstRequest =
                        CompletableFuture.supplyAsync(() -> check(racing), executor);

                // Establishment waits on the user row the uncommitted disable holds, rather than opening a session.
                assertThatThrownBy(() -> firstRequest.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                commit.countDown();
                disabling.get(10, TimeUnit.SECONDS);
                assertThat(firstRequest.get(10, TimeUnit.SECONDS).granted()).isFalse();
            } finally {
                commit.countDown();
            }
        }

        assertThat(sessions.findByOriginJti(racing.originJti())).isEmpty();
        assertThat(statusOf(agent)).isEqualTo(AccountStatus.DISABLED);
    }

    @Test
    void twoConcurrentDeletionsDeleteOnceAndTheSecondConflicts() throws Exception {
        Actor admin = actor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<Void> first = CompletableFuture.runAsync(() ->
                    transactions.executeWithoutResult(status -> {
                        lifecycle.delete(admin, agent.id(), freshKey(), CorrelationId.fresh());
                        deleted.countDown();
                        await(commit);
                    }), executor);

            try {
                await(deleted);
                CompletableFuture<IdentityCommandOutbox> second = CompletableFuture.supplyAsync(
                        () -> lifecycle.delete(admin, agent.id(), freshKey(), CorrelationId.fresh()), executor);

                assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                commit.countDown();
                first.get(10, TimeUnit.SECONDS);
                assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .cause()
                        .isInstanceOf(UserDeletedException.class);
            } finally {
                commit.countDown();
            }
        }

        assertThat(auditsFor(agent, AuditAction.USER_DELETED)).hasSize(1);
        assertThat(commandsFor(agent)).extracting(IdentityCommandOutbox::commandType)
                .containsExactly(IdentityCommandType.GLOBAL_SIGN_OUT, IdentityCommandType.DISABLE_USER);
    }
}
