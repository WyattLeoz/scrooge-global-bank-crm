package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandClaimService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;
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
 * The identity-command outbox and dispatcher against real PostgreSQL: atomic enqueue, subject
 * binding, backoff, both crash windows, per-user commit ordering across and within transactions,
 * dispatch-time CRM guards, terminal failure and concurrent claiming.
 *
 * <p><b>The identity provider is {@link InMemoryIdentityProvider}.</b> This is evidence about the
 * journal, its SQL and the transactions around it - not about Cognito. A crash is staged by
 * claiming, or claiming and calling the provider, without settling: exactly the committed state a
 * killed dispatcher leaves.
 *
 * <p>Every test starts from an empty outbox, an empty provider and the clock at {@code START}.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class IdentityCommandDispatchIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final IdentityCommandDispatchService dispatch;
    private final IdentityCommandClaimService claims;
    private final IdentityCommandService commands;
    private final IdentityCommandOutboxRepository outbox;
    private final CrmUserRepository users;
    private final InMemoryIdentityProvider provider;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    IdentityCommandDispatchIT(
            IdentityCommandDispatchService dispatch,
            IdentityCommandClaimService claims,
            IdentityCommandService commands,
            IdentityCommandOutboxRepository outbox,
            CrmUserRepository users,
            InMemoryIdentityProvider provider,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.dispatch = dispatch;
        this.claims = claims;
        this.commands = commands;
        this.outbox = outbox;
        this.users = users;
        this.provider = provider;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void startClean() {
        outbox.deleteAll();
        provider.clear();
        clock.reset(START);
    }

    private CrmUser pendingUser() {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> users.save(
                CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, START.minus(Duration.ofDays(1)))));
    }

    private CrmUser activeUser() {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT,
                    START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    private static IdentityCommandKey keyFor(CrmUser user, IdentityCommandType type) {
        return type == IdentityCommandType.CREATE_USER
                ? IdentityCommandKey.once(type, user.id())
                : IdentityCommandKey.forRequest(type, user.id(), UUID.randomUUID().toString());
    }

    private IdentityCommandOutbox enqueue(CrmUser user, IdentityCommandType type) {
        return transactions.execute(status -> commands.enqueue(user.id(), type, keyFor(user, type)));
    }

    private IdentityCommandOutbox reloaded(IdentityCommandOutbox command) {
        return outbox.findById(command.id()).orElseThrow();
    }

    private CrmUser reloaded(CrmUser user) {
        return users.findById(user.id()).orElseThrow();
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
    void aCommandCommitsOrRollsBackWithItsBusinessTransaction() {
        CrmUser user = pendingUser();
        IdentityCommandKey key = IdentityCommandKey.once(IdentityCommandType.CREATE_USER, user.id());

        assertThatThrownBy(() -> commands.enqueue(user.id(), IdentityCommandType.CREATE_USER, key))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            commands.enqueue(user.id(), IdentityCommandType.CREATE_USER, key);
            throw new IllegalStateException("the business change failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(outbox.findByIdempotencyKey(key.value())).isEmpty();
        // The rolled-back allocation is undone with it, so the user's commit order has no gap.
        assertThat(reloaded(user).identityCommandSequence()).isZero();

        IdentityCommandOutbox committed = enqueue(user, IdentityCommandType.CREATE_USER);

        assertThat(committed.userSequence()).isEqualTo(1);
        assertThat(claims.claimBatch("probe")).extracting(IdentityCommandOutbox::id).containsExactly(committed.id());
    }

    @Test
    void successfulProvisioningCompletesTheCommandAndBindsTheSubject() {
        CrmUser user = pendingUser();
        IdentityCommandOutbox create = enqueue(user, IdentityCommandType.CREATE_USER);

        IdentityDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(IdentityCommandSettlement.COMPLETED)).isEqualTo(1);
        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(reloaded(create).completedAt()).isNotNull();
        assertThat(reloaded(user).cognitoSub()).isEqualTo("subject-" + user.id());
        assertThat(provider.profileCount()).isEqualTo(1);
    }

    @Test
    void aTransientFailureWaitsForItsBackoffAndThenCompletes() {
        CrmUser user = activeUser();
        provider.holdProfile(user.id(), "subject-held");
        IdentityCommandOutbox disable = enqueue(user, IdentityCommandType.DISABLE_USER);
        provider.scriptNext(Operation.DISABLE_USER, user.id(), IdentityCommandResult.transientFailure("PROVIDER_THROTTLED"));

        dispatch.dispatchBatch();

        IdentityCommandOutbox waiting = reloaded(disable);
        assertThat(waiting.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(waiting.attemptCount()).isEqualTo(1);
        assertThat(waiting.lastError()).isEqualTo("PROVIDER_THROTTLED");
        assertThat(waiting.nextAttemptAt()).isEqualTo(START.plusSeconds(30));
        assertThat(dispatch.dispatchBatch().claimed()).isZero();

        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();

        assertThat(reloaded(disable).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(provider.profile(user.id()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void aClaimLeftByACrashedDispatcherIsRecoveredAndRetried() {
        CrmUser user = pendingUser();
        IdentityCommandOutbox create = enqueue(user, IdentityCommandType.CREATE_USER);
        claims.claimBatch("crashed-dispatcher");

        IdentityDispatchResult beforeTimeout = dispatch.dispatchBatch();
        assertThat(beforeTimeout.recoveredClaims()).isZero();
        assertThat(beforeTimeout.claimed()).isZero();

        clock.advance(Duration.ofMinutes(2));
        assertThat(dispatch.dispatchBatch().recoveredClaims()).isEqualTo(1);
        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.PENDING);

        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();

        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(reloaded(create).attemptCount()).isEqualTo(2);
    }

    @Test
    void aCrashAfterTheProviderAppliedTheChangeConvergesOnReplay() {
        CrmUser user = pendingUser();
        IdentityCommandOutbox create = enqueue(user, IdentityCommandType.CREATE_USER);
        claims.claimBatch("crashed-dispatcher");
        // The provider created the profile; the dispatcher died before settling.
        provider.createUser(user.id(), user.email());

        clock.advance(Duration.ofMinutes(2));
        dispatch.dispatchBatch();
        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();

        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(provider.profileCount()).isEqualTo(1);
        assertThat(provider.callsFor(user.id())).containsExactly(Operation.CREATE_USER, Operation.CREATE_USER);
        assertThat(reloaded(user).cognitoSub()).isEqualTo("subject-" + user.id());
    }

    @Test
    void aUsersLaterCommandWaitsForTheEarlierOneWhileOtherUsersProceed() {
        CrmUser blocked = pendingUser();
        CrmUser other = activeUser();
        provider.holdProfile(other.id(), "subject-other");
        // Same instant for all three: order within a user comes from its sequence, never the clock.
        IdentityCommandOutbox create = enqueue(blocked, IdentityCommandType.CREATE_USER);
        IdentityCommandOutbox disable = enqueue(blocked, IdentityCommandType.DISABLE_USER);
        IdentityCommandOutbox otherDisable = enqueue(other, IdentityCommandType.DISABLE_USER);
        provider.scriptNext(Operation.CREATE_USER, blocked.id(), IdentityCommandResult.transientFailure("PROVIDER_UNREACHABLE"));

        dispatch.dispatchBatch();

        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(reloaded(disable).attemptCount()).isZero();
        assertThat(reloaded(otherDisable).status()).isEqualTo(IdentityCommandStatus.COMPLETED);

        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();
        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        // Claimed in the same pass as the create would have raced it; it waits one more pass.
        assertThat(reloaded(disable).status()).isEqualTo(IdentityCommandStatus.PENDING);

        dispatch.dispatchBatch();
        assertThat(reloaded(disable).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(provider.callsFor(blocked.id()))
                .containsExactly(Operation.CREATE_USER, Operation.CREATE_USER, Operation.DISABLE_USER);
    }

    @Test
    void aTransactionThatLocksTheUserLaterIsDispatchedLaterWhateverTimeItRead() throws Exception {
        CrmUser user = pendingUser();
        CountDownLatch firstEnqueued = new CountDownLatch(1);
        CountDownLatch commitFirst = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            clock.reset(START.plusSeconds(60));
            CompletableFuture<IdentityCommandOutbox> first = CompletableFuture.supplyAsync(() ->
                    transactions.execute(status -> {
                        IdentityCommandOutbox create = commands.enqueue(user.id(), IdentityCommandType.CREATE_USER,
                                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, user.id()));
                        firstEnqueued.countDown();
                        await(commitFirst);
                        return create;
                    }), executor);
            try {
                await(firstEnqueued);
                // The second transaction reads an earlier time than the first: ordered by created_at, its
                // command would be dispatched first although its transaction commits second.
                clock.reset(START);
                CompletableFuture<IdentityCommandOutbox> second = CompletableFuture.supplyAsync(
                        () -> enqueue(user, IdentityCommandType.RESEND_INVITATION), executor);

                // It cannot allocate its place while the first transaction holds the user's row.
                assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                commitFirst.countDown();
                IdentityCommandOutbox create = first.get(10, TimeUnit.SECONDS);
                IdentityCommandOutbox resend = second.get(10, TimeUnit.SECONDS);
                assertThat(create.userSequence()).isEqualTo(1);
                assertThat(resend.userSequence()).isEqualTo(2);
                assertThat(resend.createdAt()).isBefore(create.createdAt());

                clock.reset(START.plusSeconds(60));
                dispatch.dispatchBatch();
                dispatch.dispatchBatch();

                // A resend dispatched first would find no profile and fail terminally.
                assertThat(provider.callsFor(user.id()))
                        .containsExactly(Operation.CREATE_USER, Operation.RESEND_INVITATION);
                assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
                assertThat(reloaded(resend).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
            } finally {
                commitFirst.countDown();
            }
        }
    }

    @Test
    void commandsEnqueuedInOneTransactionAreDispatchedInTheOrderTheyWereEnqueued() {
        // Ten users, so an order left to chance would come out right for all of them one time in 1024.
        List<CrmUser> activeUsers = IntStream.range(0, 10).mapToObj(i -> activeUser()).toList();
        activeUsers.forEach(user -> provider.holdProfile(user.id(), "subject-" + user.id()));

        transactions.executeWithoutResult(status -> {
            for (CrmUser user : activeUsers) {
                commands.enqueue(user.id(), IdentityCommandType.ENABLE_USER, keyFor(user, IdentityCommandType.ENABLE_USER));
                commands.enqueue(user.id(), IdentityCommandType.DISABLE_USER, keyFor(user, IdentityCommandType.DISABLE_USER));
            }
        });

        dispatch.dispatchBatch();
        dispatch.dispatchBatch();

        for (CrmUser user : activeUsers) {
            assertThat(provider.callsFor(user.id())).containsExactly(Operation.ENABLE_USER, Operation.DISABLE_USER);
            assertThat(provider.profile(user.id()).orElseThrow().enabled()).isFalse();
        }
    }

    @Test
    void anEnableForAUserDeletedSinceIsSupersededWithoutAProviderCall() {
        CrmUser user = activeUser();
        provider.holdProfile(user.id(), "subject-held");
        IdentityCommandOutbox enable = enqueue(user, IdentityCommandType.ENABLE_USER);
        transactions.executeWithoutResult(status -> users.findById(user.id()).orElseThrow().softDelete(clock.instant()));

        IdentityDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(IdentityCommandSettlement.SUPERSEDED)).isEqualTo(1);
        assertThat(reloaded(enable).status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(reloaded(enable).lastError()).isEqualTo("SUPERSEDED_BY_CRM_STATE");
        assertThat(provider.callsFor(user.id())).isEmpty();
    }

    @Test
    void aMissingProfileFailsTheCommandTerminallyAndItIsNeverRetried() {
        CrmUser user = activeUser();
        IdentityCommandOutbox disable = enqueue(user, IdentityCommandType.DISABLE_USER);

        IdentityDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.failedCommandIds()).containsExactly(disable.id());
        assertThat(reloaded(disable).status()).isEqualTo(IdentityCommandStatus.FAILED);
        assertThat(reloaded(disable).failedAt()).isNotNull();
        assertThat(reloaded(disable).lastError()).isEqualTo("PROFILE_MISSING");

        clock.advance(Duration.ofHours(1));
        assertThat(dispatch.dispatchBatch().claimed()).isZero();
        assertThat(provider.callsFor(user.id())).containsExactly(Operation.DISABLE_USER);
    }

    @Test
    void concurrentDispatchersClaimDisjointCommandsWithoutWaitingForEachOther() throws Exception {
        for (int i = 0; i < 3; i++) {
            enqueue(pendingUser(), IdentityCommandType.CREATE_USER);
        }
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<List<UUID>> first = CompletableFuture.supplyAsync(() ->
                    transactions.execute(status -> {
                        List<UUID> held = outbox.lockDispatchableBatch(clock.instant(), 2).stream()
                                .map(IdentityCommandOutbox::id).toList();
                        locked.countDown();
                        await(release);
                        return held;
                    }), executor);
            try {
                await(locked);
                // SKIP LOCKED: the second dispatcher moves past the held rows rather than queueing behind them.
                List<UUID> second = CompletableFuture
                        .supplyAsync(() -> claims.claimBatch("second-dispatcher"), executor)
                        .get(5, TimeUnit.SECONDS).stream().map(IdentityCommandOutbox::id).toList();
                release.countDown();
                List<UUID> firstIds = first.get(10, TimeUnit.SECONDS);

                assertThat(firstIds).hasSize(2);
                assertThat(second).hasSize(1).doesNotContainAnyElementsOf(firstIds);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void provisioningThatReturnsADifferentSubjectFailsAndLeavesTheUserUnchanged() {
        CrmUser user = pendingUser();
        transactions.executeWithoutResult(status ->
                users.findById(user.id()).orElseThrow().bindIdentitySubject("subject-original", clock.instant()));
        IdentityCommandOutbox create = enqueue(user, IdentityCommandType.CREATE_USER);
        provider.scriptNext(Operation.CREATE_USER, user.id(), IdentityCommandResult.succeeded("subject-other"));

        dispatch.dispatchBatch();

        assertThat(reloaded(create).status()).isEqualTo(IdentityCommandStatus.FAILED);
        assertThat(reloaded(create).lastError()).isEqualTo("SUBJECT_MISMATCH");
        assertThat(reloaded(user).cognitoSub()).isEqualTo("subject-original");
    }
}
