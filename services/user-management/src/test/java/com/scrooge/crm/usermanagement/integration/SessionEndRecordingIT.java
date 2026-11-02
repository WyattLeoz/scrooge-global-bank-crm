package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.PageHiddenService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionEndRecorder;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PostgreSQL proof that every session's end is recorded once, with the right reason and time, and
 * that a page-hidden mark survives only until the next request.
 *
 * <p>The clock only moves forward and the tests share it, so each test works with its own user
 * and judges only that user's sessions and audit rows.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class SessionEndRecordingIT {

    private final AuthorizationCheckService checks;
    private final PageHiddenService pageHidden;
    private final SessionEndRecorder recorder;
    private final LogoutService logout;
    private final CrmSessionRepository sessions;
    private final CrmUserRepository users;
    private final AuditOutboxRepository outbox;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    SessionEndRecordingIT(
            AuthorizationCheckService checks,
            PageHiddenService pageHidden,
            SessionEndRecorder recorder,
            LogoutService logout,
            CrmSessionRepository sessions,
            CrmUserRepository users,
            AuditOutboxRepository outbox,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.pageHidden = pageHidden;
        this.recorder = recorder;
        this.logout = logout;
        this.sessions = sessions;
        this.users = users;
        this.outbox = outbox;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private CrmUser activeUser() {
        UUID id = UUID.randomUUID();
        Instant now = now();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT,
                    now.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, now.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    /** Signs in a second ago and makes the first protected request, which establishes the session. */
    private SessionIdentity signIn(CrmUser user) {
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(),
                now().minusSeconds(1));
        assertThat(checks.check(identity, SessionActivity.none(), CorrelationId.fresh()).granted()).isTrue();
        return identity;
    }

    private CrmSession session(SessionIdentity identity) {
        return sessions.findByOriginJti(identity.originJti()).orElseThrow();
    }

    private List<AuditOutbox> ends(CrmUser user) {
        return outbox.findAll().stream()
                .filter(event -> event.action() == AuditAction.SESSION_ENDED)
                .filter(event -> user.id().equals(event.targetUserId()))
                .toList();
    }

    private void recordAll() {
        while (recorder.recordBatch() == SessionEndRecorder.BATCH_SIZE) {
            // drain
        }
    }

    @Test
    void aClosedTabIsRecordedOnceAsPageClosedAtTheCloseAndTheSessionIsLeftAsItWas() {
        CrmUser user = activeUser();
        SessionIdentity tab = signIn(user);
        clock.advance(Duration.ofMinutes(2));
        Instant closedAt = now();

        assertThat(pageHidden.markPageHidden(tab)).isTrue();
        clock.advance(Duration.ofMinutes(31));
        recordAll();
        recordAll();

        assertThat(ends(user)).singleElement().satisfies(event -> {
            assertThat(event.reasonCode()).isEqualTo("PAGE_CLOSED");
            assertThat(event.occurredAt()).isEqualTo(closedAt);
            assertThat(event.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
            assertThat(event.actorUserId()).isEqualTo(user.id());
            assertThat(event.idempotencyKey())
                    .isEqualTo(AuditIdempotencyKey.forSessionEnd(session(tab).id()).value());
        });
        CrmSession ended = session(tab);
        assertThat(ended.endRecordedAt()).isNotNull();
        assertThat(ended.status()).isEqualTo(SessionStatus.ACTIVE);
        assertThat(ended.terminationReason()).isNull();
    }

    @Test
    void aReloadsFirstRequestCancelsTheMarkSoTheEndIsATimeout() {
        CrmUser user = activeUser();
        SessionIdentity tab = signIn(user);
        Instant lastActivity = session(tab).lastActivityAt();

        pageHidden.markPageHidden(tab);
        assertThat(session(tab).pageHiddenAt()).isNotNull();
        clock.advance(Duration.ofSeconds(2));
        // The reloaded page asks who is signed in: a request, though not an activity.
        assertThat(checks.check(tab, SessionActivity.none(), CorrelationId.fresh()).granted()).isTrue();
        assertThat(session(tab).pageHiddenAt()).isNull();

        clock.advance(Duration.ofMinutes(31));
        recordAll();

        assertThat(ends(user)).singleElement().satisfies(event -> {
            assertThat(event.reasonCode()).isEqualTo("INACTIVITY_TIMEOUT");
            assertThat(event.occurredAt()).isEqualTo(lastActivity.plus(Duration.ofMinutes(30)));
        });
    }

    @Test
    void aPageHiddenReportOnAnExpiredSessionChangesNothing() {
        CrmUser user = activeUser();
        SessionIdentity tab = signIn(user);
        clock.advance(Duration.ofMinutes(31));

        assertThat(pageHidden.markPageHidden(tab)).isFalse();

        assertThat(session(tab).pageHiddenAt()).isNull();
        recordAll();
        assertThat(ends(user)).singleElement().extracting(AuditOutbox::reasonCode).isEqualTo("INACTIVITY_TIMEOUT");
    }

    @Test
    void aPageHiddenReportIsNotActivity() {
        CrmUser user = activeUser();
        SessionIdentity tab = signIn(user);
        Instant lastActivity = session(tab).lastActivityAt();
        clock.advance(Duration.ofMinutes(5));

        pageHidden.markPageHidden(tab);

        assertThat(session(tab).lastActivityAt()).isEqualTo(lastActivity);
    }

    @Test
    void aSessionThatIsStillLiveAndALoggedOutSessionGetNoEndRecord() {
        CrmUser user = activeUser();
        SessionIdentity live = signIn(user);
        SessionIdentity loggedOut = signIn(user);
        logout.logout(loggedOut, CorrelationId.fresh());
        clock.advance(Duration.ofMinutes(10));

        recordAll();

        assertThat(ends(user)).isEmpty();
        assertThat(session(live).endRecordedAt()).isNull();
        clock.advance(Duration.ofMinutes(25));
        recordAll();
        assertThat(ends(user)).singleElement()
                .extracting(AuditOutbox::idempotencyKey)
                .isEqualTo(AuditIdempotencyKey.forSessionEnd(session(live).id()).value());
    }

    @Test
    void twoRecordersRunningTogetherRecordEachSessionOnce() throws Exception {
        CrmUser user = activeUser();
        List<SessionIdentity> tabs = new ArrayList<>();
        for (int i = 0; i < 2 * SessionEndRecorder.BATCH_SIZE + 30; i++) {
            tabs.add(signIn(user));
        }
        clock.advance(Duration.ofMinutes(31));

        CyclicBarrier together = new CyclicBarrier(2);
        // Two threads of its own: the common pool has a single worker on a 2-CPU runner, where the
        // second recorder would never start and the first would wait at the barrier.
        int recorded;
        try (ExecutorService recorders = Executors.newFixedThreadPool(2)) {
            CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> drainAfter(together), recorders);
            CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> drainAfter(together), recorders);
            recorded = first.get(60, TimeUnit.SECONDS) + second.get(60, TimeUnit.SECONDS);
        }

        assertThat(recorded).isGreaterThanOrEqualTo(tabs.size());
        List<AuditOutbox> ends = ends(user);
        assertThat(ends).hasSize(tabs.size());
        assertThat(ends).extracting(AuditOutbox::idempotencyKey).doesNotHaveDuplicates();
        assertThat(tabs).allSatisfy(tab -> assertThat(session(tab).endRecordedAt()).isNotNull());
    }

    private int drainAfter(CyclicBarrier together) {
        try {
            together.await(30, TimeUnit.SECONDS);
        } catch (Exception interrupted) {
            throw new IllegalStateException(interrupted);
        }
        int total = 0;
        int batch;
        do {
            batch = recorder.recordBatch();
            total += batch;
        } while (batch > 0);
        return total;
    }
}
