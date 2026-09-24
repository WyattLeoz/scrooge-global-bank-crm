package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.util.List;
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
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The final pre-commit recheck against real PostgreSQL, above all its locking: a concurrent
 * disable of the actor cannot slip between the recheck and the commit of the actor's change.
 *
 * <p>A real session is established for each actor through the authorisation check first, so the
 * session row the recheck locks is the one production would lock. Only Admins and Agents are
 * created, because the database permits a single root. Imports
 * {@link AuditDispatchTestConfiguration} for its clock; its fake audit store is unused.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class MutationAuthorizationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final MutationAuthorizationService authorization;
    private final AuthorizationCheckService checks;
    private final SessionLifecycleService sessionLifecycle;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    MutationAuthorizationIT(
            MutationAuthorizationService authorization,
            AuthorizationCheckService checks,
            SessionLifecycleService sessionLifecycle,
            CrmUserRepository users,
            CrmSessionRepository sessions,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.authorization = authorization;
        this.checks = checks;
        this.sessionLifecycle = sessionLifecycle;
        this.users = users;
        this.sessions = sessions;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void resetClock() {
        clock.reset(START);
    }

    private CrmUser user(Role role) {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role,
                    START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    /** Signs the user in exactly as the entry check would, establishing their real session. */
    private Actor signedIn(CrmUser user) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), START.minusSeconds(60));
        AuthorizationDecision decision = checks.check(identity, SessionActivity.none(), CorrelationId.fresh());
        assertThat(decision.granted()).isTrue();
        return new Actor(decision.userId(), decision.role(), identity);
    }

    private AccountStatus statusOf(CrmUser user) {
        return users.findById(user.id()).orElseThrow().status();
    }

    private void disable(Actor actor, UUID targetUserId) {
        transactions.executeWithoutResult(status ->
                authorization.authorize(actor, UserOperation.DISABLE_USER, targetUserId).target().disable(clock.instant()));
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
    void anAuthorisedChangeIsAppliedToTheLockedTarget() {
        Actor admin = signedIn(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);

        disable(admin, agent.id());

        assertThat(statusOf(agent)).isEqualTo(AccountStatus.DISABLED);
    }

    @Test
    void aConcurrentDisableOfTheActorCannotSlipBetweenTheRecheckAndTheCommit() throws Exception {
        CrmUser adminUser = user(Role.ADMIN);
        Actor admin = signedIn(adminUser);
        CrmUser agent = user(Role.AGENT);
        CountDownLatch actorLocked = new CountDownLatch(1);
        CountDownLatch commitDisable = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // Root's disable of the admin, holding the admin's user row lock until released. Staged
            // directly on the entity: the point is the lock, taken exactly as every lifecycle change takes it.
            CompletableFuture<Void> disableTheActor = CompletableFuture.runAsync(() ->
                    transactions.executeWithoutResult(status -> {
                        users.findAllByIdForUpdate(List.of(adminUser.id())).getFirst().disable(clock.instant());
                        actorLocked.countDown();
                        await(commitDisable);
                    }), executor);

            try {
                await(actorLocked);
                CompletableFuture<Void> actorsChange =
                        CompletableFuture.runAsync(() -> disable(admin, agent.id()), executor);

                // The recheck waits on the actor's row rather than reading it before the disable commits.
                assertThatThrownBy(() -> actorsChange.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                commitDisable.countDown();
                disableTheActor.get(10, TimeUnit.SECONDS);

                assertThatThrownBy(() -> actorsChange.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .cause()
                        .isInstanceOfSatisfying(ActorAuthorizationException.class,
                                denied -> assertThat(denied.reason()).isEqualTo(DenialReason.ACCOUNT_NOT_ACTIVE));
            } finally {
                commitDisable.countDown();
            }
        }

        assertThat(statusOf(adminUser)).isEqualTo(AccountStatus.DISABLED);
        assertThat(statusOf(agent)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void anActorWhoseSessionEndedMidRequestIsRefusedAndNothingChanges() {
        Actor admin = signedIn(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        sessionLifecycle.terminate(sessions.findByOriginJti(admin.session().originJti()).orElseThrow().id(),
                SessionTerminationReason.LOGOUT);

        assertThatThrownBy(() -> disable(admin, agent.id()))
                .isInstanceOfSatisfying(ActorAuthorizationException.class,
                        denied -> assertThat(denied.reason()).isEqualTo(DenialReason.SESSION_TERMINATED));
        assertThat(statusOf(agent)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void anOrdinaryAdministratorCannotDisableAnotherAdministrator() {
        Actor admin = signedIn(user(Role.ADMIN));
        CrmUser otherAdmin = user(Role.ADMIN);

        assertThatThrownBy(() -> disable(admin, otherAdmin.id())).isInstanceOf(OperationNotPermittedException.class);
        assertThat(statusOf(otherAdmin)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void anUnknownTargetIsNotFoundAndADeletedTargetIsNeverModified() {
        Actor admin = signedIn(user(Role.ADMIN));
        CrmUser deletedAgent = user(Role.AGENT);
        transactions.executeWithoutResult(status ->
                users.findById(deletedAgent.id()).orElseThrow().softDelete(clock.instant()));

        assertThatThrownBy(() -> disable(admin, UUID.randomUUID())).isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> disable(admin, deletedAgent.id())).isInstanceOf(UserDeletedException.class);
        assertThat(statusOf(deletedAgent)).isEqualTo(AccountStatus.DELETED);
    }

    @Test
    void theRecheckRefusesToRunOutsideTheMutationsTransaction() {
        Actor admin = signedIn(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);

        assertThatThrownBy(() -> authorization.authorize(admin, UserOperation.DISABLE_USER, agent.id()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
