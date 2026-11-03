package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.promotion.AgentEligibilityPort;
import com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientPromotionService;
import com.scrooge.crm.clientmanagement.domain.promotion.PromotionIntentPort;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class PromotionOwnershipTransferIT {

    @MockitoBean CurrentUserAuthorizationPort authorization;
    @MockitoBean PromotionIntentPort intents;
    @MockitoBean AgentEligibilityPort eligibility;
    @Autowired MockMvcTester mvc;
    @Autowired ClientPromotionService promotions;
    @Autowired AssignmentGuardPort assignments;
    @Autowired ClientRepository clients;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired com.scrooge.crm.clientmanagement.domain.client.ClientReassignmentPort manual;

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final UUID ACTOR = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
    private static final AccessTokenIdentity ROOT = new AccessTokenIdentity("root-sub", "root-family", Instant.now(), "test-frontend-client", Set.of());
    private static final java.util.concurrent.atomic.AtomicInteger PHONE_SEQUENCE =
            new java.util.concurrent.atomic.AtomicInteger();

    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID transition = UUID.randomUUID();

    private org.springframework.test.web.servlet.request.RequestPostProcessor caller() {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(ROOT, null, List.of()));
    }

    private UUID operation = UUID.randomUUID();

    private void intent(String status) {
        when(intents.current(source)).thenReturn(new PromotionIntentPort.PromotionIntent("AGENT", transition, source, status, target, operation));
    }

    @BeforeEach
    void root() {
        when(authorization.check(any())).thenReturn(new AuthorizationDecision(true, ACTOR, UserRole.ROOT_ADMIN,
                UserAccountStatus.ACTIVE, null, Instant.now()));
        intent("TRANSFERRING");
    }

    private String path() {
        return "/internal/v1/promotion-transitions/" + transition + "/client-transfers";
    }

    private String body() {
        return "{\"agentUserId\":\"" + source + "\",\"targetAgentId\":\"" + target + "\",\"operationId\":\"" + operation + "\"}";
    }

    private Client saved(int index, ClientLifecycle lifecycle, UUID owner) {
        var profile = new ClientProfile(
                PersonName.of("Client", "firstName"),
                PersonName.of("Handover", "lastName"),
                LocalDate.of(1990, 1, 1),
                Gender.FEMALE,
                new EmailAddress("client-" + index + "-" + owner + "@example.test"),
                new PhoneNumber("+659" + String.format("%07d", PHONE_SEQUENCE.incrementAndGet())),
                new PostalAddress("1 Test Road", "Singapore", "Singapore", "Singapore", "123456"));
        Client client = TestClients.create(ClientId.generate(), ENTITY, owner.toString(), profile, Instant.now());
        if (lifecycle == ClientLifecycle.ACTIVE) {
            client.verify(ACTOR.toString(), Instant.now());
        }
        if (lifecycle == ClientLifecycle.DELETED) {
            client.softDelete(Instant.now());
        }
        return clients.saveAndFlush(client);
    }

    private String ownerOf(UUID recordId) {
        return jdbc.queryForObject("SELECT owning_agent_id FROM client_management.client WHERE record_id = ?",
                String.class, recordId);
    }

    private long updateAuditRowsFor(UUID clientId, UUID actorId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM client_management.audit_event WHERE action = 'UPDATE' AND client_id = ? AND actor_id = ?",
                Long.class, clientId, actorId.toString());
        return count == null ? 0L : count;
    }

    @Test
    void rootMovesEveryNonDeletedClientOnceAndReportsTheEmptyBlock() throws Exception {
        Client inactive = saved(1, ClientLifecycle.INACTIVE, source);
        Client active = saved(2, ClientLifecycle.ACTIVE, source);
        Client deleted = saved(3, ClientLifecycle.DELETED, source);
        UUID otherAgent = UUID.randomUUID();
        Client foreign = saved(4, ClientLifecycle.INACTIVE, otherAgent);
        assignments.block(ENTITY, transition, source);

        var result = mvc.post().uri(path()).with(caller()).header("X-Correlation-ID", "original-transfer").contentType("application/json").content(body()).exchange();
        assertThat(result).hasStatusOk();
        assertThat(result.getResponse().getContentAsString())
                .contains("\"transferredCount\":2", "\"remainingAssignmentCount\":0", "\"blockActive\":true");
        // The retry remains safe even if the receiver is disabled after the committed move.
        org.mockito.Mockito.doThrow(new com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException())
                .when(eligibility).assertEligibleTarget(target);
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body()))
                .hasStatusOk().bodyJson().extractingPath("$.transferredCount").isEqualTo(2);

        assertThat(ownerOf(inactive.recordId())).isEqualTo(target.toString());
        assertThat(ownerOf(active.recordId())).isEqualTo(target.toString());
        assertThat(ownerOf(deleted.recordId())).isEqualTo(source.toString());
        assertThat(ownerOf(foreign.recordId())).isEqualTo(otherAgent.toString());
        assertThat(updateAuditRowsFor(inactive.clientId().value(), ACTOR)).isEqualTo(1);
        assertThat(updateAuditRowsFor(active.clientId().value(), ACTOR)).isEqualTo(1);
        assertThat(updateAuditRowsFor(deleted.clientId().value(), ACTOR)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_management.audit_event WHERE client_id IN (?, ?) AND action = 'UPDATE' AND correlation_id = 'original-transfer'",
                Long.class, inactive.clientId().value(), active.clientId().value())).isEqualTo(2L);
    }

    @Test
    void anIneligibleReceivingAgentIsRefusedAndNothingMoves() {
        Client client = saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        doThrow(new ClientOwnershipTargetIneligibleException()).when(eligibility).assertEligibleTarget(target);

        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body()))
                .hasStatus(409)
                .bodyJson().extractingPath("$.code").asString().isEqualTo("ineligible-transfer-target");
        assertThat(ownerOf(client.recordId())).isEqualTo(source.toString());
    }

    @Test
    void refusedAttemptCannotMoveClientsLaterEvenIfTheReceiverBecomesEligible() {
        Client client = saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        doThrow(new ClientOwnershipTargetIneligibleException()).when(eligibility).assertEligibleTarget(target);
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body())).hasStatus(409);
        org.mockito.Mockito.doNothing().when(eligibility).assertEligibleTarget(target);
        // A delayed request for the refused operation ID still cannot move anything.
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body())).hasStatus(409);
        assertThat(ownerOf(client.recordId())).isEqualTo(source.toString());
        // Only a fresh UM reservation may attempt the move again.
        operation = UUID.randomUUID();
        intent("TRANSFERRING");
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body())).hasStatusOk();
        assertThat(ownerOf(client.recordId())).isEqualTo(target.toString());
        assertThat(updateAuditRowsFor(client.clientId().value(), ACTOR)).isEqualTo(1);
    }

    @Test
    void aReceivingAgentUnderTheirOwnHandoverIsRefused() {
        Client client = saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        assignments.block(ENTITY, UUID.randomUUID(), target);

        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body()))
                .hasStatus(409);
        assertThat(ownerOf(client.recordId())).isEqualTo(source.toString());
    }

    @Test
    void aCancelledTransitionCanNoLongerMoveClients() {
        Client client = saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        assignments.cancel(ENTITY, transition, source);

        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body()))
                .hasStatus(409);
        assertThat(ownerOf(client.recordId())).isEqualTo(source.toString());
    }

    @Test
    void thePromotedAgentCannotBeTheirOwnReceiver() {
        saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);

        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json")
                .content("{\"agentUserId\":\"" + source + "\",\"targetAgentId\":\"" + source + "\",\"operationId\":\"" + operation + "\"}"))
                .hasStatus(409)
                .bodyJson().extractingPath("$.code").asString().isEqualTo("ineligible-transfer-target");
    }

    @Test
    void nonRootCallersCannotTransfer() {
        saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        when(authorization.check(any())).thenReturn(new AuthorizationDecision(true, UUID.randomUUID(), UserRole.AGENT,
                UserAccountStatus.ACTIVE, null, Instant.now()));

        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json").content(body()))
                .hasStatus(403);
    }

    private com.scrooge.crm.clientmanagement.domain.security.Actor adminActor() {
        return new com.scrooge.crm.clientmanagement.domain.security.Actor("root-sub", "root-family", Instant.now(),
                "human-client", Set.of(), ACTOR, ENTITY, UserRole.ROOT_ADMIN);
    }

    @Test void manualSelectionIsAtomicAndReplayCannotMoveClientsTwice() {
        Client a = saved(1, ClientLifecycle.ACTIVE, source);
        Client b = saved(2, ClientLifecycle.INACTIVE, source);
        var command = new com.scrooge.crm.clientmanagement.domain.client.ClientReassignment(source, target,
                List.of(a.clientId().value()), false);
        String key = UUID.randomUUID().toString();
        assertThat(manual.transfer(adminActor(), command, key, "manual-test")).isEqualTo(1);
        assertThat(manual.transfer(adminActor(), command, key, "manual-retry")).isEqualTo(1);
        assertThat(ownerOf(a.recordId())).isEqualTo(target.toString());
        assertThat(ownerOf(b.recordId())).isEqualTo(source.toString());
        assertThat(updateAuditRowsFor(a.clientId().value(), ACTOR)).isEqualTo(1);
        assertThat(clients.findByClientId(a.clientId().value()).orElseThrow().lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
        assertThatThrownBy(() -> manual.transfer(adminActor(),
            new com.scrooge.crm.clientmanagement.domain.client.ClientReassignment(source, target, List.of(b.clientId().value()), false), key, "different-input"))
            .isInstanceOf(com.scrooge.crm.clientmanagement.domain.shared.DomainException.class);
        assertThat(ownerOf(b.recordId())).isEqualTo(source.toString());
    }

    @Test void staleSelectionRollsBackEveryClient() {
        Client a = saved(1, ClientLifecycle.INACTIVE, source);
        Client elsewhere = saved(2, ClientLifecycle.INACTIVE, UUID.randomUUID());
        assertThatThrownBy(() -> manual.transfer(adminActor(),
            new com.scrooge.crm.clientmanagement.domain.client.ClientReassignment(source, target,
                List.of(a.clientId().value(), elsewhere.clientId().value()), false), UUID.randomUUID().toString(), "stale-test"))
            .isInstanceOf(com.scrooge.crm.clientmanagement.domain.shared.DomainException.class);
        assertThat(ownerOf(a.recordId())).isEqualTo(source.toString());
        assertThat(updateAuditRowsFor(a.clientId().value(), ACTOR)).isZero();
    }

    @Test void manualAllIncludesOwnersMissingFromTheUserDirectoryAndExcludesDeletedClients() {
        Client a = saved(1, ClientLifecycle.INACTIVE, source);
        Client b = saved(2, ClientLifecycle.DELETED, source);
        assertThat(manual.owners(adminActor(), "owner-test")).contains(source.toString());
        assertThat(manual.transfer(adminActor(), new com.scrooge.crm.clientmanagement.domain.client.ClientReassignment(
            source, target, List.of(), true), UUID.randomUUID().toString(), "all-test")).isEqualTo(1);
        assertThat(ownerOf(a.recordId())).isEqualTo(target.toString());
        assertThat(ownerOf(b.recordId())).isEqualTo(source.toString());
    }

    @Test void manualTransferCannotBypassPromotionGuards() {
        Client client = saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);
        assertThatThrownBy(() -> manual.transfer(adminActor(), new com.scrooge.crm.clientmanagement.domain.client.ClientReassignment(
            source, target, List.of(), true), UUID.randomUUID().toString(), "guard-test"))
            .isInstanceOf(com.scrooge.crm.clientmanagement.domain.shared.DomainException.class);
        assertThat(ownerOf(client.recordId())).isEqualTo(source.toString());
    }

    @Test void releasingACompletedPromotionAllowsAssignmentAndKeepsTheOldBlockTerminal() {
        assignments.block(ENTITY, transition, source);
        when(intents.current(source)).thenReturn(new PromotionIntentPort.PromotionIntent("ADMIN", transition, source, "COMPLETED"));
        promotions.releaseCompleted(ROOT, transition, source);
        promotions.releaseCompleted(ROOT, transition, source);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> assignments.assertCanAssign(ENTITY, source.toString()));
        assertThat(assignments.block(ENTITY, transition, source).blockActive()).isFalse();
    }

    @Test
    void transferWaitsForTheGuardLockSoNoClientCanAppearMidMove() throws Exception {
        saved(1, ClientLifecycle.INACTIVE, source);
        assignments.block(ENTITY, transition, source);

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject(
                        "SELECT active_transition_id FROM client_management.agent_assignment_guard"
                                + " WHERE legal_entity_id = ? AND agent_user_id = ? FOR UPDATE",
                        (rs, row) -> rs.getObject(1, UUID.class), ENTITY, source.toString());
                locked.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test release timed out");
                } catch (InterruptedException exception) {
                    throw new RuntimeException(exception);
                }
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var transfer = executor.submit(() -> promotions.transfer(ROOT, transition, source, target, "corr-transfer", operation));
            try {
                assertThatThrownBy(() -> transfer.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            holder.get(5, TimeUnit.SECONDS);
            assertThat(transfer.get(5, TimeUnit.SECONDS).transferredCount()).isEqualTo(1);
        } finally {
            release.countDown();
        }
    }
}
