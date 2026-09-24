package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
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

/**
 * Session establishment and activity against real PostgreSQL: one session and one login per
 * refresh-token family under concurrent first requests, refusals that write nothing, rows that
 * are never reopened, and an activity update that cannot revive or rewind a session.
 *
 * <p>Imports {@link AuditDispatchTestConfiguration} for its advancing clock; its fake audit store
 * is unused here. Each test creates its own user and family, so no global row count is asserted.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class SessionEstablishmentIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** Cognito's auth_time is whole seconds; the first protected request follows a minute later. */
    private static final Instant AUTH_TIME = START.minusSeconds(60);

    private final AuthorizationCheckService checks;
    private final SessionLifecycleService sessionLifecycle;
    private final CrmSessionRepository sessions;
    private final CrmUserRepository users;
    private final AuditOutboxRepository outbox;
    private final SessionPolicy policy;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    SessionEstablishmentIT(
            AuthorizationCheckService checks,
            SessionLifecycleService sessionLifecycle,
            CrmSessionRepository sessions,
            CrmUserRepository users,
            AuditOutboxRepository outbox,
            SessionPolicy policy,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.sessionLifecycle = sessionLifecycle;
        this.sessions = sessions;
        this.users = users;
        this.outbox = outbox;
        this.policy = policy;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void resetClock() {
        clock.reset(START);
    }

    private CrmUser activeUser() {
        return activeUser(user -> {
        });
    }

    /** An onboarded agent bound to its own Cognito subject, optionally changed before commit. */
    private CrmUser activeUser(Consumer<CrmUser> change) {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> {
            CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT,
                    START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            change.accept(user);
            return users.save(user);
        });
    }

    private static SessionIdentity newFamily(CrmUser user, Instant authTime) {
        return new SessionIdentity(user.cognitoSub(), "family-" + UUID.randomUUID(), authTime);
    }

    private AuthorizationDecision check(SessionIdentity identity, SessionActivity activity) {
        return checks.check(identity, activity, CorrelationId.fresh());
    }

    private List<CrmSession> sessionsOf(CrmUser user) {
        return sessions.findAll().stream().filter(session -> session.userId().equals(user.id())).toList();
    }

    private List<AuditOutbox> loginsOf(CrmUser user) {
        return outbox.findAll().stream()
                .filter(record -> record.action() == AuditAction.LOGIN_SUCCEEDED)
                .filter(record -> user.id().equals(record.targetUserId()))
                .toList();
    }

    private CrmSession sessionFor(SessionIdentity identity) {
        return sessions.findByOriginJti(identity.originJti()).orElseThrow();
    }

    @Test
    void theFirstCheckEstablishesOneSessionAnchoredAtTheOriginalAuthenticationTimeAndRecordsTheLogin() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);

        AuthorizationDecision decision = check(identity, SessionActivity.none());

        assertThat(decision.granted()).isTrue();
        assertThat(decision.userId()).isEqualTo(user.id());
        assertThat(decision.role()).isEqualTo(Role.AGENT);

        CrmSession session = sessionFor(identity);
        // By ID: each load is a separate detached instance, and the entity defines no equality.
        assertThat(sessionsOf(user)).extracting(CrmSession::id).containsExactly(session.id());
        assertThat(session.cognitoSub()).isEqualTo(user.cognitoSub());
        assertThat(session.authenticatedAt()).isEqualTo(AUTH_TIME);
        assertThat(session.lastActivityAt()).isEqualTo(AUTH_TIME);
        assertThat(session.status()).isEqualTo(SessionStatus.ACTIVE);

        assertThat(loginsOf(user)).singleElement().satisfies(login -> {
            assertThat(login.occurredAt()).isEqualTo(AUTH_TIME);
            assertThat(login.actorUserId()).isEqualTo(user.id());
            assertThat(login.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
            assertThat(login.idempotencyKey()).isEqualTo(
                    AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, identity).value());
        });
    }

    @Test
    void laterChecksAndRefreshedTokensOnTheSameFamilyReuseTheSessionAndRecordNoFurtherLogin() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);

        check(identity, SessionActivity.none());
        clock.advance(Duration.ofMinutes(5));
        // A refreshed token keeps the family's origin_jti and original auth_time.
        AuthorizationDecision afterRefresh = check(
                new SessionIdentity(identity.subject(), identity.originJti(), AUTH_TIME), SessionActivity.none());

        assertThat(afterRefresh.granted()).isTrue();
        assertThat(sessionsOf(user)).hasSize(1);
        assertThat(loginsOf(user)).hasSize(1);
        assertThat(sessionFor(identity).authenticatedAt()).isEqualTo(AUTH_TIME);
    }

    @Test
    void concurrentFirstRequestsEstablishOneSessionAndOneLogin() throws Exception {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);
        CountDownLatch startTogether = new CountDownLatch(1);

        List<CompletableFuture<AuthorizationDecision>> requests = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                requests.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        startTogether.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                    return check(identity, SessionActivity.none());
                }, executor));
            }
            startTogether.countDown();
            CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);
        }

        assertThat(requests).allSatisfy(request -> assertThat(request.join().granted()).isTrue());
        assertThat(sessionsOf(user)).hasSize(1);
        assertThat(loginsOf(user)).hasSize(1);
    }

    @Test
    void aDisabledUserIsDeniedAndGetsNeitherASessionNorALogin() {
        CrmUser user = activeUser(active -> active.disable(START.minus(Duration.ofHours(1))));

        AuthorizationDecision decision = check(newFamily(user, AUTH_TIME), SessionActivity.none());

        assertThat(decision.denialReason()).isEqualTo(DenialReason.ACCOUNT_NOT_ACTIVE);
        assertThat(sessionsOf(user)).isEmpty();
        assertThat(loginsOf(user)).isEmpty();
    }

    @Test
    void aNeverUsedTokenCannotEstablishAfterReenableButANewSignInCan() {
        CrmUser user = activeUser();
        SessionIdentity stale = newFamily(user, AUTH_TIME);
        transactions.execute(status -> {
            CrmUser locked = users.findByCognitoSubForUpdate(user.cognitoSub()).orElseThrow();
            locked.disable(START.minusSeconds(10));
            locked.enable(START.minusSeconds(5));
            return null;
        });

        assertThat(check(stale, SessionActivity.none()).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);
        assertThat(sessionsOf(user)).isEmpty();
        assertThat(loginsOf(user)).isEmpty();

        SessionIdentity fresh = newFamily(user, START);
        assertThat(check(fresh, SessionActivity.none()).granted()).isTrue();
        assertThat(sessionsOf(user)).hasSize(1);
    }

    @Test
    void aUserWithAPendingCredentialTransitionGetsNoNewSession() {
        CrmUser user = activeUser(active -> active.beginCredentialTransition(
                UUID.randomUUID(), CredentialTransitionType.PASSWORD_CHANGE, START.minus(Duration.ofMinutes(10))));

        AuthorizationDecision decision = check(newFamily(user, AUTH_TIME), SessionActivity.none());

        assertThat(decision.denialReason()).isEqualTo(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        assertThat(sessionsOf(user)).isEmpty();
        assertThat(loginsOf(user)).isEmpty();
    }

    @Test
    void aSubjectBoundToNoUserIsDenied() {
        SessionIdentity stranger = new SessionIdentity("unbound-" + UUID.randomUUID(), "family-" + UUID.randomUUID(), AUTH_TIME);

        AuthorizationDecision decision = check(stranger, SessionActivity.none());

        assertThat(decision.denialReason()).isEqualTo(DenialReason.ACCOUNT_UNKNOWN);
        assertThat(sessions.existsByOriginJti(stranger.originJti())).isFalse();
    }

    @Test
    void aTokenAuthenticatedPastTheAbsoluteDeadlineEstablishesNothing() {
        CrmUser user = activeUser();

        AuthorizationDecision decision = check(newFamily(user, START.minus(Duration.ofHours(9))), SessionActivity.none());

        assertThat(decision.denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_ABSOLUTE);
        assertThat(sessionsOf(user)).isEmpty();
        assertThat(loginsOf(user)).isEmpty();
    }

    @Test
    void aTerminatedFamilyIsNeverReopenedOrReplaced() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);
        check(identity, SessionActivity.none());
        sessionLifecycle.terminate(sessionFor(identity).id(), SessionTerminationReason.LOGOUT);

        AuthorizationDecision decision = check(identity, new SessionActivity(true, true));

        assertThat(decision.denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);
        assertThat(sessionsOf(user)).singleElement()
                .satisfies(session -> assertThat(session.status()).isEqualTo(SessionStatus.TERMINATED));
        assertThat(loginsOf(user)).hasSize(1);
    }

    @Test
    void aFamilyCannotBeUsedByAnotherSubjectOrAChangedAuthenticationTime() {
        CrmUser owner = activeUser();
        CrmUser other = activeUser();
        SessionIdentity identity = newFamily(owner, AUTH_TIME);
        check(identity, SessionActivity.none());

        AuthorizationDecision borrowed = check(
                new SessionIdentity(other.cognitoSub(), identity.originJti(), AUTH_TIME), SessionActivity.none());
        AuthorizationDecision reAnchored = check(
                new SessionIdentity(owner.cognitoSub(), identity.originJti(), START), SessionActivity.none());

        assertThat(borrowed.denialReason()).isEqualTo(DenialReason.SESSION_IDENTITY_MISMATCH);
        assertThat(reAnchored.denialReason()).isEqualTo(DenialReason.SESSION_IDENTITY_MISMATCH);
        assertThat(sessionsOf(other)).isEmpty();
        assertThat(sessionFor(identity).authenticatedAt()).isEqualTo(AUTH_TIME);
    }

    @Test
    void onlyAQualifyingCheckAdvancesTheInactivityDeadline() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);
        check(identity, SessionActivity.none());
        clock.advance(Duration.ofMinutes(10));

        check(identity, SessionActivity.none());
        check(identity, new SessionActivity(true, false));
        check(identity, new SessionActivity(false, true));
        assertThat(sessionFor(identity).lastActivityAt()).isEqualTo(AUTH_TIME);

        assertThat(check(identity, new SessionActivity(true, true)).granted()).isTrue();
        assertThat(sessionFor(identity).lastActivityAt()).isEqualTo(clock.instant());
    }

    @Test
    void anExpiredSessionCannotReviveItselfByReportingActivity() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);
        check(identity, SessionActivity.none());
        // Exactly at the inactivity deadline, which is already too late.
        clock.reset(AUTH_TIME.plus(policy.inactivityTimeout()));

        AuthorizationDecision decision = check(identity, new SessionActivity(true, true));

        assertThat(decision.denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_INACTIVITY);
        assertThat(sessionFor(identity).lastActivityAt()).isEqualTo(AUTH_TIME);
    }

    @Test
    void theActivityUpdateNeverMovesBackwardsNorTouchesATerminatedSession() {
        CrmUser user = activeUser();
        SessionIdentity identity = newFamily(user, AUTH_TIME);
        check(identity, SessionActivity.none());
        UUID sessionId = sessionFor(identity).id();
        Instant now = START.plus(Duration.ofMinutes(5));

        Integer advanced = transactions.execute(status ->
                sessions.recordQualifyingActivity(sessionId, now, policy.inactivityCutoff(now), policy.absoluteCutoff(now)));
        Integer rewound = transactions.execute(status -> sessions.recordQualifyingActivity(
                sessionId, now.minusSeconds(30), policy.inactivityCutoff(now), policy.absoluteCutoff(now)));
        assertThat(advanced).isEqualTo(1);
        assertThat(rewound).isZero();
        assertThat(sessionFor(identity).lastActivityAt()).isEqualTo(now);

        sessionLifecycle.terminate(sessionId, SessionTerminationReason.LOGOUT);
        Instant later = now.plusSeconds(60);
        Integer onTerminated = transactions.execute(status ->
                sessions.recordQualifyingActivity(sessionId, later, policy.inactivityCutoff(later), policy.absoluteCutoff(later)));

        assertThat(onTerminated).isZero();
        assertThat(sessionFor(identity).status()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(sessionFor(identity).lastActivityAt()).isEqualTo(now);
    }
}
