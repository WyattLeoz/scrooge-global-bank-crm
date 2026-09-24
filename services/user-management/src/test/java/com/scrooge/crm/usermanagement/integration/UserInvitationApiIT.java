package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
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
 * Invitations through HTTP against real PostgreSQL: the pending user, its CREATE_USER command and its
 * audit record commit together; the email reservation holds for case variants, disabled and deleted
 * owners and a genuinely concurrent duplicate; and resend is authorised, idempotent and delivered in
 * the user's command order.
 *
 * <p><b>JWT decoding and the identity provider are fake.</b> Tokens are prepared Cognito-shaped claims;
 * the provider is {@link InMemoryIdentityProvider}, so this is evidence about the outbox, constraints
 * and transactions - not about Cognito, whose invitation behaviour is UM-026's to evidence.
 *
 * <p>Users accumulate across tests, so assertions name IDs and addresses rather than counting rows.
 * Root is a database singleton, created at most once per class.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureMockMvc
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class})
@MockitoBean(types = JwtDecoder.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class UserInvitationApiIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static CrmUser root;

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final CrmUserRepository users;
    private final AuditOutboxRepository auditOutbox;
    private final IdentityCommandOutboxRepository commandOutbox;
    private final IdentityCommandDispatchService dispatch;
    private final InMemoryIdentityProvider provider;
    private final UserInvitationService invitations;
    private final AuthorizationCheckService checks;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    UserInvitationApiIT(
            MockMvcTester mvc,
            JwtDecoder jwtDecoder,
            CrmUserRepository users,
            AuditOutboxRepository auditOutbox,
            IdentityCommandOutboxRepository commandOutbox,
            IdentityCommandDispatchService dispatch,
            InMemoryIdentityProvider provider,
            UserInvitationService invitations,
            AuthorizationCheckService checks,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.auditOutbox = auditOutbox;
        this.commandOutbox = commandOutbox;
        this.dispatch = dispatch;
        this.provider = provider;
        this.invitations = invitations;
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

    private CrmUser pendingUser(Role role) {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> users.save(
                CrmUser.invite(id, "Ada", "Lovelace", "pending-" + id + "@example.test", role, START.minus(Duration.ofDays(1)))));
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

    private Actor signedIn(CrmUser user) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), clock.instant().minusSeconds(60));
        AuthorizationDecision decision = checks.check(identity, SessionActivity.none(), CorrelationId.fresh());
        assertThat(decision.granted()).isTrue();
        return new Actor(decision.userId(), decision.role(), identity);
    }

    private void change(CrmUser user, Consumer<CrmUser> change) {
        transactions.executeWithoutResult(status -> change.accept(users.findById(user.id()).orElseThrow()));
    }

    private MvcTestResult create(String bearer, String idempotencyKey, String body) {
        return mvc.post().uri("/api/v1/users")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult resend(String bearer, UUID target, String idempotencyKey) {
        return mvc.post().uri("/api/v1/users/" + target + "/invitation-resends")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .exchange();
    }

    private static String body(String email, String role) {
        return "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"email\":\"" + email + "\",\"role\":\"" + role + "\"}";
    }

    private static String uniqueEmail() {
        return "Invitee-" + UUID.randomUUID() + "@Example.test";
    }

    private static String freshKey() {
        return "invite-" + UUID.randomUUID();
    }

    private static UUID commandId(MvcTestResult response) throws Exception {
        return UUID.fromString(JsonPath.read(response.getResponse().getContentAsString(), "$.commandId"));
    }

    private IdentityCommandOutbox command(MvcTestResult response) throws Exception {
        return commandOutbox.findById(commandId(response)).orElseThrow();
    }

    private Optional<AuditOutbox> audit(AuditAction action, String idempotencyKey) {
        return auditOutbox.findByIdempotencyKey(AuditIdempotencyKey.forRequest(action, idempotencyKey).value());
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
    void anAdministratorInvitesAnAgentAndTheUserItsCommandAndItsAuditCommitTogether() throws Exception {
        CrmUser admin = user(Role.ADMIN);
        String email = uniqueEmail();
        String key = freshKey();

        MvcTestResult response = create(bearerFor(admin), key, body("  " + email + " ", "AGENT"));

        assertThat(response).hasStatus(202).bodyJson().extractingPath("$.status").isEqualTo("ACCEPTED");
        IdentityCommandOutbox command = command(response);
        CrmUser invited = users.findById(command.userId()).orElseThrow();
        assertThat(command.commandType()).isEqualTo(IdentityCommandType.CREATE_USER);
        assertThat(command.idempotencyKey()).isEqualTo(IdentityCommandKey.once(IdentityCommandType.CREATE_USER, invited.id()).value());
        assertThat(invited.status()).isEqualTo(AccountStatus.PENDING);
        assertThat(invited.role()).isEqualTo(Role.AGENT);
        assertThat(invited.email()).isEqualTo(email);
        assertThat(invited.emailNormalized()).isEqualTo(email.toLowerCase(Locale.ROOT));
        assertThat(invited.cognitoSub()).isNull();
        assertThat(invited.onboardingCompletedAt()).isNull();
        AuditOutbox audit = audit(AuditAction.USER_CREATED, key).orElseThrow();
        assertThat(audit.actorUserId()).isEqualTo(admin.id());
        assertThat(audit.targetUserId()).isEqualTo(invited.id());
    }

    @Test
    void dispatchingTheCreationProvisionsTheProfileBindsItsSubjectAndLeavesTheUserPending() throws Exception {
        IdentityCommandOutbox command = command(create(bearerFor(user(Role.ADMIN)), freshKey(), body(uniqueEmail(), "AGENT")));

        dispatch.dispatchBatch();

        CrmUser invited = users.findById(command.userId()).orElseThrow();
        assertThat(commandOutbox.findById(command.id()).orElseThrow().status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(invited.cognitoSub()).isEqualTo(provider.profile(invited.id()).orElseThrow().subject());
        assertThat(invited.status()).isEqualTo(AccountStatus.PENDING);
    }

    @Test
    void aReplayedCreationReturnsTheSameCommandAndCreatesNoSecondUser() throws Exception {
        String admin = bearerFor(user(Role.ADMIN));
        String email = uniqueEmail();
        String key = freshKey();

        UUID first = commandId(create(admin, key, body(email, "AGENT")));
        MvcTestResult replay = create(admin, key, body(email, "AGENT"));

        assertThat(replay).hasStatus(202);
        assertThat(commandId(replay)).isEqualTo(first);
        UUID invitedId = commandOutbox.findById(first).orElseThrow().userId();
        assertThat(users.findByEmailNormalized(email.toLowerCase(Locale.ROOT))).get().extracting(CrmUser::id).isEqualTo(invitedId);
    }

    @Test
    void reusingAKeyForDifferentDetailsIsAConflictAndCreatesNothing() throws Exception {
        String admin = bearerFor(user(Role.ADMIN));
        String key = freshKey();
        String otherEmail = uniqueEmail();
        assertThat(create(admin, key, body(uniqueEmail(), "AGENT"))).hasStatus(202);

        assertThat(create(admin, key, body(otherEmail, "AGENT"))).hasStatus(409);

        assertThat(users.existsByEmailNormalized(otherEmail.toLowerCase(Locale.ROOT))).isFalse();
    }

    @Test
    void aReservedEmailIsRefusedForCaseVariantsAndForDisabledAndDeletedOwners() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser owner = user(Role.AGENT);
        String variant = owner.email().toUpperCase(Locale.ROOT);

        assertThat(create(admin, freshKey(), body(variant, "AGENT")))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("EMAIL_UNAVAILABLE");
        change(owner, u -> u.disable(clock.instant()));
        assertThat(create(admin, freshKey(), body(variant, "AGENT"))).hasStatus(409);
        change(owner, u -> u.softDelete(clock.instant()));
        assertThat(create(admin, freshKey(), body(variant, "AGENT"))).hasStatus(409);
    }

    @Test
    void onlyRootInvitesAdministratorsAndNobodyInvitesRootOrIsInvitedByAnAgent() {
        String admin = bearerFor(user(Role.ADMIN));
        String agent = bearerFor(user(Role.AGENT));
        String rootBearer = bearerFor(root());
        String adminEmail = uniqueEmail();

        assertThat(create(admin, freshKey(), body(adminEmail, "ADMIN"))).hasStatus(403);
        assertThat(create(agent, freshKey(), body(uniqueEmail(), "AGENT"))).hasStatus(403);
        assertThat(create(rootBearer, freshKey(), body(uniqueEmail(), "ROOT_ADMIN"))).hasStatus(400);
        assertThat(users.existsByEmailNormalized(adminEmail.toLowerCase(Locale.ROOT))).isFalse();

        assertThat(create(rootBearer, freshKey(), body(adminEmail, "ADMIN"))).hasStatus(202);
        assertThat(users.findByEmailNormalized(adminEmail.toLowerCase(Locale.ROOT))).get()
                .extracting(CrmUser::role).isEqualTo(Role.ADMIN);
    }

    @Test
    void aConcurrentDuplicateCreationLosesOnTheEmailConstraintAndLeavesNoTrace() throws Exception {
        Actor admin = signedIn(user(Role.ADMIN));
        String email = "race-" + UUID.randomUUID() + "@example.test";
        String loserKey = freshKey();
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch loserStarted = new CountDownLatch(1);
        CountDownLatch commitFirst = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // A competing creation that has inserted the address but not committed: invisible to the
            // loser's reservation pre-check, so only the unique index can stop the loser.
            CompletableFuture<Void> first = CompletableFuture.runAsync(() ->
                    transactions.executeWithoutResult(status -> {
                        users.saveAndFlush(CrmUser.invite(
                                UUID.randomUUID(), "First", "Winner", email, Role.AGENT, clock.instant()));
                        inserted.countDown();
                        await(commitFirst);
                    }), executor);

            try {
                await(inserted);
                CompletableFuture<IdentityCommandOutbox> second = CompletableFuture.supplyAsync(() -> {
                    loserStarted.countDown();
                    return invitations.create(admin,
                            new NewUser(new UserName("Second", "Loser"),
                                    email.toUpperCase(Locale.ROOT), Role.AGENT),
                            loserKey, CorrelationId.fresh());
                }, executor);
                await(loserStarted);

                // Past the pre-check, the loser waits on the unique index instead of succeeding.
                assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                commitFirst.countDown();
                first.get(10, TimeUnit.SECONDS);

                assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .cause()
                        .isInstanceOfSatisfying(DataIntegrityViolationException.class, violation ->
                                // The unique-violation state GlobalExceptionHandler answers with 409; any other is a 500.
                                assertThat(violation.getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class,
                                        sql -> assertThat(sql.getSQLState()).isEqualTo("23505")));
            } finally {
                commitFirst.countDown();
            }
        }

        assertThat(users.findByEmailNormalized(email)).get().extracting(CrmUser::firstName).isEqualTo("First");
        assertThat(audit(AuditAction.USER_CREATED, loserKey)).isEmpty();
    }

    @Test
    void replayingAnotherAdministratorsKeyIsAConflictAndCreatesNothing() throws Exception {
        String firstAdmin = bearerFor(user(Role.ADMIN));
        String secondAdmin = bearerFor(user(Role.ADMIN));
        String email = uniqueEmail();
        String key = freshKey();
        UUID original = commandId(create(firstAdmin, key, body(email, "AGENT")));

        assertThat(create(secondAdmin, key, body(email, "AGENT"))).hasStatus(409);

        UUID invitedId = commandOutbox.findById(original).orElseThrow().userId();
        assertThat(users.findByEmailNormalized(email.toLowerCase(Locale.ROOT))).get().extracting(CrmUser::id).isEqualTo(invitedId);
    }

    @Test
    void anExpiredInvitationStaysPendingKeepsItsEmailAndIsResentInCommandOrder() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        String email = uniqueEmail();
        UUID invitedId = command(create(bearerFor(adminUser), freshKey(), body(email, "AGENT"))).userId();
        dispatch.dispatchBatch();

        // Cognito's one-day temporary password has expired; nothing local changes.
        clock.advance(Duration.ofDays(2));
        String admin = bearerFor(adminUser);
        assertThat(users.findById(invitedId).orElseThrow().status()).isEqualTo(AccountStatus.PENDING);
        assertThat(create(admin, freshKey(), body(email, "AGENT"))).hasStatus(409);

        String key = freshKey();
        MvcTestResult response = resend(admin, invitedId, key);
        assertThat(response).hasStatus(202);
        dispatch.dispatchBatch();

        assertThat(command(response).commandType()).isEqualTo(IdentityCommandType.RESEND_INVITATION);
        assertThat(commandOutbox.findById(commandId(response)).orElseThrow().status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(provider.callsFor(invitedId)).containsExactly(Operation.CREATE_USER, Operation.RESEND_INVITATION);
        AuditOutbox audit = audit(AuditAction.USER_INVITATION_RESENT, key).orElseThrow();
        assertThat(audit.actorUserId()).isEqualTo(adminUser.id());
        assertThat(audit.targetUserId()).isEqualTo(invitedId);
    }

    @Test
    void resendingForAnOnboardedUserIsAConflictAndRecordsNothing() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        String key = freshKey();

        assertThat(resend(admin, agent.id(), key))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_PENDING");

        assertThat(commandOutbox.findByIdempotencyKey(
                IdentityCommandKey.forRequest(IdentityCommandType.RESEND_INVITATION, agent.id(), key).value())).isEmpty();
        assertThat(audit(AuditAction.USER_INVITATION_RESENT, key)).isEmpty();
    }

    @Test
    void aReplayedResendAfterOnboardingReturnsTheOriginalCommand() throws Exception {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser invited = pendingUser(Role.AGENT);
        String key = freshKey();

        UUID first = commandId(resend(admin, invited.id(), key));
        change(invited, u -> u.activate("cognito-sub-" + invited.id(), clock.instant()));
        MvcTestResult replay = resend(admin, invited.id(), key);

        assertThat(replay).hasStatus(202);
        assertThat(commandId(replay)).isEqualTo(first);
    }

    @Test
    void anOrdinaryAdministratorCannotResendForAnAdministratorAndDeletedOrUnknownTargetsAreRefused() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser pendingAdmin = pendingUser(Role.ADMIN);
        CrmUser deleted = pendingUser(Role.AGENT);
        change(deleted, u -> u.softDelete(clock.instant()));

        assertThat(resend(admin, pendingAdmin.id(), freshKey())).hasStatus(403);
        assertThat(resend(admin, deleted.id(), freshKey()))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
        assertThat(resend(admin, UUID.randomUUID(), freshKey())).hasStatus(404);
        assertThat(resend(bearerFor(root()), pendingAdmin.id(), freshKey())).hasStatus(202);
    }
}
