package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Onboarding completion through the real filter chain and PostgreSQL: a pending user with verified
 * password and TOTP set-up becomes active exactly once, partial or unverifiable set-up changes nothing,
 * and the exempted route gives a pending user no other CRM access.
 *
 * <p><b>JWT decoding and the identity provider are fake.</b> The provider is
 * {@link InMemoryIdentityProvider}; whether Cognito reports these states as assumed is UM-026's to
 * evidence against a real user pool.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureMockMvc
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class})
@MockitoBean(types = JwtDecoder.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class OnboardingApiIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final String PATH = "/api/v1/me/onboarding-completions";

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AuditOutboxRepository auditOutbox;
    private final InMemoryIdentityProvider provider;
    private final OnboardingService onboarding;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    OnboardingApiIT(
            MockMvcTester mvc,
            JwtDecoder jwtDecoder,
            CrmUserRepository users,
            CrmSessionRepository sessions,
            AuditOutboxRepository auditOutbox,
            InMemoryIdentityProvider provider,
            OnboardingService onboarding,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.sessions = sessions;
        this.auditOutbox = auditOutbox;
        this.provider = provider;
        this.onboarding = onboarding;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void startClean() {
        provider.clear();
        clock.reset(START);
    }

    private record Token(String bearer, SessionIdentity identity) {
    }

    /** A Cognito-shaped access token for the subject, from a fresh refresh-token family. */
    private Token tokenFor(String subject) {
        String value = "token-" + UUID.randomUUID();
        SessionIdentity identity = new SessionIdentity(subject, "family-" + UUID.randomUUID(),
                Instant.ofEpochSecond(clock.instant().minusSeconds(60).getEpochSecond()));
        when(jwtDecoder.decode(value)).thenReturn(Jwt.withTokenValue(value)
                .header("alg", "RS256")
                .issuedAt(clock.instant())
                .expiresAt(clock.instant().plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", "test-human-client")
                .subject(subject)
                .claim("origin_jti", identity.originJti())
                .claim("auth_time", identity.authenticatedAt().getEpochSecond())
                .build());
        return new Token("Bearer " + value, identity);
    }

    /** An invited user whose CREATE_USER already provisioned a provider profile and bound its subject. */
    private CrmUser provisioned() {
        UUID id = UUID.randomUUID();
        String subject = "subject-" + id;
        CrmUser user = transactions.execute(status -> {
            CrmUser invited = CrmUser.invite(id, "Ada", "Lovelace", "invitee-" + id + "@example.test", Role.AGENT,
                    START.minus(Duration.ofHours(2)));
            invited.bindIdentitySubject(subject, START.minus(Duration.ofHours(1)));
            return users.save(invited);
        });
        provider.holdProfile(id, subject);
        return user;
    }

    private InMemoryIdentityProvider.HeldProfile profileOf(CrmUser user) {
        return provider.profile(user.id()).orElseThrow();
    }

    private void change(CrmUser user, Consumer<CrmUser> change) {
        transactions.executeWithoutResult(status -> change.accept(users.findById(user.id()).orElseThrow()));
    }

    private CrmUser reloaded(CrmUser user) {
        return users.findById(user.id()).orElseThrow();
    }

    private MvcTestResult complete(Token token, String idempotencyKey) {
        return mvc.post().uri(PATH)
                .header(HttpHeaders.AUTHORIZATION, token.bearer())
                .header("Idempotency-Key", idempotencyKey)
                .exchange();
    }

    private Optional<AuditOutbox> completionAudit(String idempotencyKey) {
        return auditOutbox.findByIdempotencyKey(
                AuditIdempotencyKey.forRequest(AuditAction.USER_ONBOARDING_COMPLETED, idempotencyKey).value());
    }

    private static String freshKey() {
        return "onboard-" + UUID.randomUUID();
    }

    @Test
    void aPendingUserWhoFinishedSetupIsActivatedAuditedAndThenSignsInNormally() {
        CrmUser invited = provisioned();
        profileOf(invited).completeOnboarding();
        Token token = tokenFor(invited.cognitoSub());
        String key = freshKey();

        assertThat(complete(token, key)).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("ACTIVE");

        CrmUser activated = reloaded(invited);
        assertThat(activated.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(activated.onboardingCompletedAt()).isEqualTo(START);
        assertThat(activated.cognitoSub()).isEqualTo(invited.cognitoSub());
        AuditOutbox audit = completionAudit(key).orElseThrow();
        assertThat(audit.actorUserId()).isEqualTo(invited.id());
        assertThat(audit.targetUserId()).isEqualTo(invited.id());
        // Completion establishes no session; the next ordinary request does.
        assertThat(sessions.findByOriginJti(token.identity().originJti())).isEmpty();
        assertThat(mvc.get().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token.bearer()))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(invited.id().toString());
        assertThat(sessions.findByOriginJti(token.identity().originJti())).isPresent();
    }

    @Test
    void aBootstrappedRootWithCompletedProviderSetupActivatesAndKeepsItsRootRole() {
        UUID id = UUID.randomUUID();
        String subject = "root-subject-" + id;
        CrmUser root = transactions.execute(status -> {
            CrmUser pending = CrmUser.bootstrapRoot(id, "Root", "Administrator", "root-" + id + "@example.test",
                    START.minus(Duration.ofHours(2)));
            pending.bindIdentitySubject(subject, START.minus(Duration.ofHours(1)));
            return users.save(pending);
        });
        provider.holdProfile(root.id(), subject).completeOnboarding();
        Token token = tokenFor(subject);
        String key = freshKey();

        assertThat(complete(token, key)).hasStatusOk().bodyJson().extractingPath("$.role").isEqualTo("ROOT_ADMIN");
        assertThat(reloaded(root).status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(completionAudit(key)).isPresent();
        assertThat(mvc.get().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token.bearer()))
                .hasStatusOk().bodyJson().extractingPath("$.role").isEqualTo("ROOT_ADMIN");
    }

    @Test
    void aDisabledCrmAccountCannotUseCompletedProviderSetupToReactivateItself() {
        CrmUser disabled = provisioned();
        profileOf(disabled).completeOnboarding();
        change(disabled, user -> {
            user.activate(user.cognitoSub(), START.minusSeconds(120));
            user.disable(START.minusSeconds(90));
        });
        String key = freshKey();

        assertThat(complete(tokenFor(disabled.cognitoSub()), key)).hasStatus(403);
        assertThat(reloaded(disabled).status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(completionAudit(key)).isEmpty();
    }

    @Test
    void aPasswordOnlySetupStaysPendingAndChangesNothing() {
        CrmUser invited = provisioned();
        profileOf(invited).completePasswordSetup();
        String key = freshKey();

        assertThat(complete(tokenFor(invited.cognitoSub()), key))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("ONBOARDING_INCOMPLETE");

        assertThat(reloaded(invited).status()).isEqualTo(AccountStatus.PENDING);
        assertThat(reloaded(invited).onboardingCompletedAt()).isNull();
        assertThat(completionAudit(key)).isEmpty();
    }

    @Test
    void aProviderOutageFailsClosedAndARetryAfterItCompletes() {
        CrmUser invited = provisioned();
        profileOf(invited).completeOnboarding();
        provider.scriptThrow(Operation.FIND_USER, invited.id(), new IdentityProviderUnavailableException("PROVIDER_UNREACHABLE"));
        Token token = tokenFor(invited.cognitoSub());

        assertThat(complete(token, freshKey()))
                .hasStatus(503).bodyJson().extractingPath("$.code").isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
        assertThat(reloaded(invited).status()).isEqualTo(AccountStatus.PENDING);

        assertThat(complete(token, freshKey())).hasStatusOk();
        assertThat(reloaded(invited).status()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void theProviderIsReadWithNoTransactionOpen() {
        CrmUser invited = provisioned();
        profileOf(invited).completeOnboarding();
        AtomicReference<Boolean> transactionOpen = new AtomicReference<>();
        provider.scriptFindUserCheck(invited.id(),
                () -> transactionOpen.set(TransactionSynchronizationManager.isActualTransactionActive()));

        assertThat(complete(tokenFor(invited.cognitoSub()), freshKey())).hasStatusOk();

        // D5: a slow or repeated provider call must not pin a pooled connection or hold the user row lock.
        assertThat(transactionOpen.get()).isFalse();
    }

    @Test
    void repeatedCompletionIsIdempotentWhateverTheKey() {
        CrmUser invited = provisioned();
        profileOf(invited).completeOnboarding();
        Token token = tokenFor(invited.cognitoSub());
        String firstKey = freshKey();
        String secondKey = freshKey();

        assertThat(complete(token, firstKey)).hasStatusOk();
        Instant completedAt = reloaded(invited).onboardingCompletedAt();
        clock.advance(Duration.ofMinutes(1));

        assertThat(complete(token, firstKey)).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("ACTIVE");
        assertThat(complete(token, secondKey)).hasStatusOk();

        assertThat(reloaded(invited).onboardingCompletedAt()).isEqualTo(completedAt);
        assertThat(completionAudit(firstKey)).isPresent();
        assertThat(completionAudit(secondKey)).isEmpty();
    }

    @Test
    void concurrentCompletionsActivateOnceAndAuditOnce() throws Exception {
        CrmUser invited = provisioned();
        profileOf(invited).completeOnboarding();
        SessionIdentity identity = tokenFor(invited.cognitoSub()).identity();
        String firstKey = freshKey();
        String secondKey = freshKey();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<CrmUser> first = CompletableFuture.supplyAsync(
                    () -> onboarding.complete(identity, firstKey, CorrelationId.fresh()), executor);
            CompletableFuture<CrmUser> second = CompletableFuture.supplyAsync(
                    () -> onboarding.complete(identity, secondKey, CorrelationId.fresh()), executor);

            assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(AccountStatus.ACTIVE);
            assertThat(second.get(10, TimeUnit.SECONDS).status()).isEqualTo(AccountStatus.ACTIVE);
        }
        assertThat(List.of(firstKey, secondKey).stream().map(this::completionAudit).filter(Optional::isPresent)).hasSize(1);
    }

    @Test
    void theOnboardingRouteGrantsAPendingUserNothingElse() {
        CrmUser invited = provisioned();
        Token token = tokenFor(invited.cognitoSub());
        String name = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}";
        String newUser = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"email\":\"x-" + UUID.randomUUID()
                + "@example.test\",\"role\":\"AGENT\"}";

        assertThat(mvc.get().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token.bearer())).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/users").header(HttpHeaders.AUTHORIZATION, token.bearer())).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/users/" + invited.id()).header(HttpHeaders.AUTHORIZATION, token.bearer())).hasStatus(403);
        assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token.bearer())
                .header("Idempotency-Key", freshKey()).contentType(MediaType.APPLICATION_JSON).content(name)).hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/users").header(HttpHeaders.AUTHORIZATION, token.bearer())
                .header("Idempotency-Key", freshKey()).contentType(MediaType.APPLICATION_JSON).content(newUser)).hasStatus(403);

        assertThat(sessions.findByOriginJti(token.identity().originJti())).isEmpty();
        assertThat(reloaded(invited).status()).isEqualTo(AccountStatus.PENDING);
        assertThat(reloaded(invited).firstName()).isEqualTo("Ada");
    }

    @Test
    void aStrangersTokenOrADeletedInvitationCannotComplete() {
        assertThat(complete(tokenFor("subject-nobody-" + UUID.randomUUID()), freshKey())).hasStatus(403);

        CrmUser deleted = provisioned();
        profileOf(deleted).completeOnboarding();
        change(deleted, u -> u.softDelete(clock.instant()));

        assertThat(complete(tokenFor(deleted.cognitoSub()), freshKey())).hasStatus(403);
        assertThat(reloaded(deleted).status()).isEqualTo(AccountStatus.DELETED);
    }

    @Test
    void aProviderProfileHoldingAnotherSubjectCannotActivateTheUser() {
        CrmUser invited = provisioned();
        provider.holdProfile(invited.id(), "subject-somebody-else").completeOnboarding();

        assertThat(complete(tokenFor(invited.cognitoSub()), freshKey())).hasStatus(403);

        assertThat(reloaded(invited).status()).isEqualTo(AccountStatus.PENDING);
    }
}
