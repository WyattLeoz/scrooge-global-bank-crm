package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The directory, direct reads and name edits through HTTP against real PostgreSQL: the entry check
 * establishes a real session, reads run the real deleted-filtering queries, and a rename commits
 * with its audit outbox row or not at all.
 *
 * <p><b>Only JWT decoding is faked</b>, returning prepared Cognito-shaped claims; signature and
 * claim validation are {@code CognitoAccessTokenValidatorTest}'s. The final audit store is the fake
 * from {@link AuditDispatchTestConfiguration} and is never dispatched to here.
 *
 * <p>Users accumulate across the tests in this class's database, so assertions name user IDs rather
 * than counting totals. Root is a database singleton, so it is created at most once per class.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureMockMvc
@Import(AuditDispatchTestConfiguration.class)
@MockitoBean(types = JwtDecoder.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class UserProfileApiIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final String NAME = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}";

    /** The one root this class's database may hold. */
    private static CrmUser root;

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final CrmUserRepository users;
    private final AuditOutboxRepository outbox;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    UserProfileApiIT(
            MockMvcTester mvc,
            JwtDecoder jwtDecoder,
            CrmUserRepository users,
            AuditOutboxRepository outbox,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.outbox = outbox;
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
            CrmUser user = role == Role.ROOT_ADMIN
                    ? CrmUser.bootstrapRoot(id, "Root", "Admin", "root-" + id + "@example.test", START.minus(Duration.ofDays(1)))
                    : CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, START.minus(Duration.ofDays(1)));
            user.activate("cognito-sub-" + id, START.minus(Duration.ofHours(23)));
            return users.save(user);
        });
    }

    private CrmUser root() {
        if (root == null) {
            root = user(Role.ROOT_ADMIN);
        }
        return root;
    }

    /** A fresh token family for the user; its first request establishes the CRM session. */
    private String bearerFor(CrmUser user) {
        String token = "token-" + UUID.randomUUID();
        when(jwtDecoder.decode(token)).thenReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .issuedAt(START)
                .expiresAt(START.plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", "test-human-client")
                .subject(user.cognitoSub())
                .claim("origin_jti", "family-" + UUID.randomUUID())
                .claim("auth_time", START.minusSeconds(60).getEpochSecond())
                .build());
        return "Bearer " + token;
    }

    private void change(CrmUser user, Consumer<CrmUser> change) {
        transactions.executeWithoutResult(status -> change.accept(users.findById(user.id()).orElseThrow()));
    }

    private CrmUser reloaded(CrmUser user) {
        return users.findById(user.id()).orElseThrow();
    }

    private Optional<AuditOutbox> auditFor(String idempotencyKey) {
        return outbox.findByIdempotencyKey(
                AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, idempotencyKey).value());
    }

    private MvcTestResult get(String bearer, String path) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, bearer).exchange();
    }

    private MvcTestResult rename(String bearer, String path, String idempotencyKey, String body) {
        return mvc.patch().uri(path)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private static String freshKey() {
        return "rename-" + UUID.randomUUID();
    }

    @Test
    void theDirectoryShowsDisabledUsersAndHidesDeletedOnes() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser disabled = user(Role.AGENT);
        CrmUser deleted = user(Role.AGENT);
        change(disabled, u -> u.disable(clock.instant()));
        change(deleted, u -> u.softDelete(clock.instant()));

        MvcTestResult page = get(admin, "/api/v1/users?size=100");

        assertThat(page).hasStatusOk().bodyText().contains(disabled.id().toString()).doesNotContain(deleted.id().toString());
        assertThat(page).bodyJson().extractingPath("$.items[?(@.id=='" + disabled.id() + "')].status")
                .asArray().containsExactly("DISABLED");
    }

    @Test
    void pagesDoNotOverlapAndReportTheSameTotal() throws Exception {
        String admin = bearerFor(user(Role.ADMIN));
        user(Role.AGENT);

        String first = get(admin, "/api/v1/users?page=0&size=1").getResponse().getContentAsString();
        String second = get(admin, "/api/v1/users?page=1&size=1").getResponse().getContentAsString();

        assertThat((Integer) JsonPath.read(first, "$.totalItems")).isGreaterThanOrEqualTo(2)
                .isEqualTo((Integer) JsonPath.read(second, "$.totalItems"));
        assertThat((String) JsonPath.read(first, "$.items[0].id")).isNotEqualTo(JsonPath.read(second, "$.items[0].id"));
    }

    @Test
    void aDeletedUserAndAnUnknownIdAreIndistinguishableOnADirectRead() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser deleted = user(Role.AGENT);
        change(deleted, u -> u.softDelete(clock.instant()));

        for (UUID id : List.of(deleted.id(), UUID.randomUUID())) {
            MvcTestResult response = get(admin, "/api/v1/users/" + id);
            assertThat(response).hasStatus(404).bodyText().doesNotContainIgnoringCase("deleted");
            assertThat(response).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_FOUND");
            assertThat(response).bodyJson().extractingPath("$.detail").isEqualTo("The user was not found.");
            assertThat(response).bodyJson().extractingPath("$.type").isEqualTo("urn:crm:problem:user-not-found");
        }
    }

    @Test
    void anAgentReadsOnlyTheirOwnProfile() {
        CrmUser agentUser = user(Role.AGENT);
        String agent = bearerFor(agentUser);
        CrmUser otherAgent = user(Role.AGENT);

        assertThat(get(agent, "/api/v1/users")).hasStatus(403);
        assertThat(get(agent, "/api/v1/users/" + otherAgent.id())).hasStatus(403);
        // An unknown ID is refused the same way, so an Agent cannot probe which IDs exist.
        assertThat(get(agent, "/api/v1/users/" + UUID.randomUUID())).hasStatus(403);
        assertThat(get(agent, "/api/v1/users/" + agentUser.id()))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(agentUser.id().toString());
        assertThat(get(agent, "/api/v1/me"))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(agentUser.id().toString());
    }

    @Test
    void anAdministratorRenamesAnAgentAndTheChangeCommitsWithItsAuditRecord() {
        CrmUser adminUser = user(Role.ADMIN);
        CrmUser agent = user(Role.AGENT);
        String key = freshKey();

        assertThat(rename(bearerFor(adminUser), "/api/v1/users/" + agent.id(), key, NAME))
                .hasStatusOk().bodyJson().extractingPath("$.firstName").isEqualTo("Grace");

        assertThat(reloaded(agent).firstName()).isEqualTo("Grace");
        assertThat(reloaded(agent).lastName()).isEqualTo("Hopper");
        AuditOutbox audit = auditFor(key).orElseThrow();
        assertThat(audit.action()).isEqualTo(AuditAction.USER_PROFILE_UPDATED);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
        assertThat(audit.actorUserId()).isEqualTo(adminUser.id());
        assertThat(audit.targetUserId()).isEqualTo(agent.id());
    }

    @Test
    void aReplayedRenameConvergesAndANoOpRenameIsNotAudited() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        String key = freshKey();
        String noOpKey = freshKey();

        assertThat(rename(admin, "/api/v1/users/" + agent.id(), key, NAME)).hasStatusOk();
        UUID firstEventId = auditFor(key).orElseThrow().eventId();

        assertThat(rename(admin, "/api/v1/users/" + agent.id(), key, NAME)).hasStatusOk();
        assertThat(rename(admin, "/api/v1/users/" + agent.id(), noOpKey, NAME)).hasStatusOk();

        assertThat(auditFor(key).orElseThrow().eventId()).isEqualTo(firstEventId);
        assertThat(auditFor(noOpKey)).isEmpty();
    }

    @Test
    void reusingAnIdempotencyKeyForDifferentNamesIsAConflictAndChangesNothing() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);
        String key = freshKey();
        assertThat(rename(admin, "/api/v1/users/" + agent.id(), key, NAME)).hasStatusOk();

        assertThat(rename(admin, "/api/v1/users/" + agent.id(), key, "{\"firstName\":\"Katherine\",\"lastName\":\"Johnson\"}"))
                .hasStatus(409);

        assertThat(reloaded(agent).firstName()).isEqualTo("Grace");
    }

    @Test
    void anOrdinaryAdministratorCannotRenameAnotherAdministratorOrRoot() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser otherAdmin = user(Role.ADMIN);
        String key = freshKey();

        assertThat(rename(admin, "/api/v1/users/" + otherAdmin.id(), key, NAME)).hasStatus(403);
        assertThat(rename(admin, "/api/v1/users/" + root().id(), freshKey(), NAME)).hasStatus(403);

        assertThat(reloaded(otherAdmin).firstName()).isEqualTo("Ada");
        assertThat(reloaded(root()).firstName()).isEqualTo("Root");
        assertThat(auditFor(key)).isEmpty();
    }

    @Test
    void rootRenamesANonRootAdministrator() {
        CrmUser otherAdmin = user(Role.ADMIN);

        assertThat(rename(bearerFor(root()), "/api/v1/users/" + otherAdmin.id(), freshKey(), NAME)).hasStatusOk();

        assertThat(reloaded(otherAdmin).lastName()).isEqualTo("Hopper");
    }

    @Test
    void anAgentCannotRenameAnotherAgentButRenamesThemselvesOnEitherRoute() {
        CrmUser agentUser = user(Role.AGENT);
        String agent = bearerFor(agentUser);
        CrmUser otherAgent = user(Role.AGENT);

        assertThat(rename(agent, "/api/v1/users/" + otherAgent.id(), freshKey(), NAME)).hasStatus(403);
        assertThat(reloaded(otherAgent).firstName()).isEqualTo("Ada");

        String key = freshKey();
        assertThat(rename(agent, "/api/v1/me", key, NAME)).hasStatusOk();
        assertThat(reloaded(agentUser).firstName()).isEqualTo("Grace");
        AuditOutbox audit = auditFor(key).orElseThrow();
        assertThat(audit.actorUserId()).isEqualTo(agentUser.id());
        assertThat(audit.targetUserId()).isEqualTo(agentUser.id());

        assertThat(rename(agent, "/api/v1/users/" + agentUser.id(), freshKey(), "{\"firstName\":\"Ada\",\"lastName\":\"Byron\"}"))
                .hasStatusOk();
        assertThat(reloaded(agentUser).lastName()).isEqualTo("Byron");
    }

    @Test
    void renamingADeletedAgentIsAConflictAndNeverTouchesTheRow() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser deleted = user(Role.AGENT);
        change(deleted, u -> u.softDelete(clock.instant()));

        assertThat(rename(admin, "/api/v1/users/" + deleted.id(), freshKey(), NAME))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");

        assertThat(reloaded(deleted).firstName()).isEqualTo("Ada");
        assertThat(reloaded(deleted).status()).isEqualTo(AccountStatus.DELETED);
    }

    @Test
    void aProtectedFieldInANameEditIsRejectedAndChangesNothing() {
        String admin = bearerFor(user(Role.ADMIN));
        CrmUser agent = user(Role.AGENT);

        assertThat(rename(admin, "/api/v1/users/" + agent.id(), freshKey(),
                "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"role\":\"ADMIN\"}")).hasStatus(400);

        assertThat(reloaded(agent).role()).isEqualTo(Role.AGENT);
        assertThat(reloaded(agent).firstName()).isEqualTo("Ada");
    }
}
