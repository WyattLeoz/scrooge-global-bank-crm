package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.promotion.*;
import com.scrooge.crm.clientmanagement.domain.security.*;
import com.scrooge.crm.clientmanagement.domain.client.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class PromotionAssignmentIT {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");
    @MockitoBean CurrentUserAuthorizationPort authorization;
    @MockitoBean PromotionIntentPort intents;
    @Autowired MockMvcTester mvc;
    @Autowired AssignmentGuardPort assignments;
    @Autowired ClientRepository clients;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    private static final String ENTITY = "SG-TEST-ENTITY";
    private final UUID agent = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    private org.springframework.test.web.servlet.request.RequestPostProcessor caller() {
        var identity = new AccessTokenIdentity("root-sub", "root-family", Instant.now(), "human-client", Set.of());
        return authentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of()));
    }
    private void intent(String status) {
        when(intents.current(agent)).thenReturn(new PromotionIntentPort.PromotionIntent("AGENT", id, agent, status));
    }
    @BeforeEach void root() {
        when(authorization.check(any())).thenReturn(new AuthorizationDecision(true, UUID.randomUUID(), UserRole.ROOT_ADMIN,
                UserAccountStatus.ACTIVE, null, Instant.now()));
        intent("PENDING");
    }
    private String path() { return "/internal/v1/promotion-transitions/" + id; }

    @Test void rootCanBlockButNormalClientAccessAndNonRootPromotionStayDenied() {
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json")
                .content("{\"agentUserId\":\"" + agent + "\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.blockActive").isEqualTo(true);
        assertThat(mvc.get().uri("/api/v1/clients").with(caller())).hasStatus(403);
        when(authorization.check(any())).thenReturn(new AuthorizationDecision(true, agent, UserRole.AGENT,
                UserAccountStatus.ACTIVE, null, Instant.now()));
        assertThat(mvc.get().uri(path()).with(caller())).hasStatus(403);
        assertThat(mvc.get().uri(path())).hasStatus(401);
    }

    @Test void cancellationRequiresCommittedIntentAndCannotBeUndoneByADelayedStart() {
        assignments.block(ENTITY, id, agent);
        assertThat(mvc.delete().uri(path() + "?agentUserId=" + agent).with(caller())).hasStatus(409);
        intent("CANCELLING");
        assertThat(mvc.delete().uri(path() + "?agentUserId=" + agent).with(caller())).hasStatus(204);
        intent("PENDING");
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json")
                .content("{\"agentUserId\":\"" + agent + "\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.blockActive").isEqualTo(false);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> assignments.assertCanAssign(ENTITY, agent.toString()));
    }

    @Test void cancellationBeforeRemoteBlockStillPreventsALateBlockFromAppearing() {
        intent("CANCELLING");
        assertThat(mvc.delete().uri(path() + "?agentUserId=" + agent).with(caller())).hasStatus(204);
        assertThat(assignments.block(ENTITY, id, agent).blockActive()).isFalse();
    }

    @Test void mismatchedTargetCannotEstablishAnAssignmentBlock() {
        when(intents.current(agent)).thenReturn(new PromotionIntentPort.PromotionIntent("AGENT", id, UUID.randomUUID(), "PENDING"));
        assertThat(mvc.post().uri(path()).with(caller()).contentType("application/json")
                .content("{\"agentUserId\":\"" + agent + "\"}" )).hasStatus(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_promotion_transition WHERE id = ?", Long.class, id)).isZero();
    }

    @Test void activePointerMustReferenceAnExistingTransitionForTheSameAgentAndEntity() {
        assignments.block(ENTITY, id, agent);
        UUID otherAgent = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        assignments.block(ENTITY, otherId, otherAgent);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_assignment_guard SET active_transition_id = ? WHERE legal_entity_id = ? AND agent_user_id = ?",
                otherId, ENTITY, agent.toString())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_assignment_guard SET active_transition_id = ? WHERE legal_entity_id = ? AND agent_user_id = ?",
                UUID.randomUUID(), ENTITY, agent.toString())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM agent_promotion_transition WHERE id = ?", id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(assignments.current(ENTITY, id).blockActive()).isTrue();
    }

    @Test void retriesPreserveFirstCancellationAndStateChangeTimestamps() {
        assignments.block(ENTITY, id, agent);
        var initialGuard = jdbc.queryForMap("SELECT created_at, updated_at FROM agent_assignment_guard WHERE legal_entity_id = ? AND agent_user_id = ?",
                ENTITY, agent.toString());
        assignments.block(ENTITY, id, agent);
        assertThat(jdbc.queryForMap("SELECT created_at, updated_at FROM agent_assignment_guard WHERE legal_entity_id = ? AND agent_user_id = ?",
                ENTITY, agent.toString())).isEqualTo(initialGuard);
        assignments.cancel(ENTITY, id, agent);
        var cancelled = jdbc.queryForMap("SELECT created_at, updated_at, cancelled_at FROM agent_promotion_transition WHERE id = ?", id);
        assertThat(cancelled.get("cancelled_at")).isNotNull();
        var clearedGuard = jdbc.queryForMap("SELECT created_at, updated_at FROM agent_assignment_guard WHERE legal_entity_id = ? AND agent_user_id = ?",
                ENTITY, agent.toString());
        assignments.cancel(ENTITY, id, agent);
        assertThat(assignments.block(ENTITY, id, agent).blockActive()).isFalse();
        assertThat(jdbc.queryForMap("SELECT created_at, updated_at, cancelled_at FROM agent_promotion_transition WHERE id = ?", id))
                .isEqualTo(cancelled);
        assertThat(jdbc.queryForMap("SELECT created_at, updated_at FROM agent_assignment_guard WHERE legal_entity_id = ? AND agent_user_id = ?",
                ENTITY, agent.toString())).isEqualTo(clearedGuard);
    }

    @Test void assignmentBlockSerializesWithAnAlreadyRunningClientCreation() throws Exception {
        CountDownLatch saved = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var create = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                assignments.assertCanAssign(ENTITY, agent.toString());
                clients.saveAndFlush(client());
                saved.countDown();
                try { if (!commit.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test commit timed out"); }
                catch (InterruptedException exception) { throw new RuntimeException(exception); }
            }));
            assertThat(saved.await(5, TimeUnit.SECONDS)).isTrue();
            var block = executor.submit(() -> assignments.block(ENTITY, id, agent));
            try {
                assertThatThrownBy(() -> block.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally { commit.countDown(); }
            create.get(5, TimeUnit.SECONDS);
            assertThat(block.get(5, TimeUnit.SECONDS).remainingAssignmentCount()).isEqualTo(1);
        } finally { commit.countDown(); }
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                assignments.assertCanAssign(ENTITY, agent.toString()))).isInstanceOf(ClientConflictException.class);
    }

    private Client client() {
        var profile = new ClientProfile(PersonName.of("Ada", "firstName"), PersonName.of("Lovelace", "lastName"),
                LocalDate.of(1990, 1, 1), Gender.FEMALE, new EmailAddress(agent + "@example.test"), new PhoneNumber("+6591234567"),
                new PostalAddress("1 Test Road", "Singapore", "Singapore", "Singapore", "123456"));
        return Client.create(ClientId.generate(), ENTITY, agent.toString(), profile, Instant.now());
    }
}
