package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalAuditActivityAdapter;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalDatabaseResetService;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalFixtures;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalIdentityAuthenticationFilter;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Real PostgreSQL proof of the local-console Validation Workspace support: capability discovery, the
 * dedicated-database guard, deterministic seed/reset, the local identity filter, and the local audit
 * activity read.
 */
@SpringBootTest(properties = "crm.user-management.legal-entity-id=SG-TEST-ENTITY")
@AutoConfigureMockMvc
@ActiveProfiles({ "test", "local-console" })
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class LocalValidationWorkspaceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    /** The guard compares against the real database name, so point it at the Testcontainers database. */
    @DynamicPropertySource
    static void validationDatabaseName(DynamicPropertyRegistry registry) {
        registry.add("crm.local-console.database", () -> SharedDatabase.Container.postgres().getDatabaseName());
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort assignments;

    @BeforeEach
    void resetDatabase() {
        new LocalDatabaseResetService(jdbc, guard(), java.time.Clock.systemUTC()).reset("test");
    }

    @Test
    void resetInventoryMatchesTheMigratedSchemaExactly() {
        List<String> actual = jdbc.queryForList(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'client_management' ORDER BY tablename", String.class);
        assertThat(actual)
            .filteredOn(table -> !table.equals("flyway_schema_history"))
            .containsExactlyInAnyOrderElementsOf(java.util.stream.Stream.concat(
                LocalDatabaseResetService.TABLES.stream(), LocalDatabaseResetService.PRESERVED_TABLES.stream()).toList());
    }

    @Test
    void fixtureResetLeavesTheRetiredOutreachExportTables() throws Exception {
        mvc.perform(post("/local-validation/v1/seed")
                .header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned")).andExpect(status().isOk());
        UUID snapshot = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO outreach_snapshot_receipt (snapshot_id, legal_entity_id, caller_id, idempotency_key,
                schema_version, captured_at, expires_at, total_clients)
            VALUES (?, ?, 'reset-test-machine', ?, 1, now(), now() + interval '24 hours', 1)
            """, snapshot, ENTITY, UUID.randomUUID());
        jdbc.update("""
            INSERT INTO outreach_snapshot_client (snapshot_id, client_id, page_cursor, payload)
            VALUES (?, ?, ?, '{}'::jsonb)
            """, snapshot, UUID.randomUUID(), UUID.randomUUID());
        mvc.perform(post("/local-validation/v1/reset")
                .header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned")
                .contentType("application/json").content("{\"confirm\":true,\"reason\":\"isolated regression test\"}"))
                .andExpect(status().isOk());
        assertThat(count("client")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outreach_snapshot_client WHERE snapshot_id = ?",
                Long.class, snapshot)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outreach_snapshot_receipt WHERE snapshot_id = ?",
                Long.class, snapshot)).isEqualTo(1L);
    }

    @Test
    void capabilitiesAreAnonymousAndAdvertiseEnabledFeatures() throws Exception {
        mvc.perform(get("/local-validation/v1/capabilities"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.legalEntityId").value(ENTITY))
            .andExpect(jsonPath("$.features.reset").value(true))
            .andExpect(jsonPath("$.features.seed").value(true))
            .andExpect(jsonPath("$.features.importRuns").value(true))
            .andExpect(jsonPath("$.presets.length()").isNumber());
    }

    @Test
    void supportRoutesRequireAValidLocalIdentity() throws Exception {
        mvc.perform(get("/local-validation/v1/fixtures"))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/local-validation/v1/fixtures").header(LocalIdentityAuthenticationFilter.HEADER, "unknown-preset"))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/local-validation/v1/fixtures").header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.clients.length()").value(LocalFixtures.clients(ENTITY).size()));
    }

    @Test
    void seedIsDeterministicAndResetClearsIt() throws Exception {
        mvc.perform(post("/local-validation/v1/seed").header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned"))
            .andExpect(status().isOk());

        assertThat(count("client")).isEqualTo(LocalFixtures.clients(ENTITY).size());
        assertThat(count("bank_account")).isEqualTo(LocalFixtures.accounts().size());
        assertThat(count("bank_transaction")).isEqualTo(LocalFixtures.transactions().size());

        // A second seed is idempotent.
        mvc.perform(post("/local-validation/v1/seed").header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned"))
            .andExpect(status().isOk());
        assertThat(count("client")).isEqualTo(LocalFixtures.clients(ENTITY).size());

        mvc.perform(post("/local-validation/v1/reset")
                .header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned")
                .contentType("application/json")
                .content("{\"confirm\":true,\"reason\":\"integration test\"}"))
            .andExpect(status().isOk());
        assertThat(count("client")).isZero();
        assertThat(count("bank_transaction")).isZero();
    }

    @Test
    void seedingCannotAssignClientsToAnAgentWhosePromotionIsBlockingAssignments() throws Exception {
        UUID agent = UUID.fromString(LocalFixtures.clients(ENTITY).getFirst().owningAgentId());
        UUID transition = UUID.randomUUID();
        assignments.block(ENTITY, transition, agent);
        mvc.perform(post("/local-validation/v1/seed").header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned"))
            .andExpect(status().isConflict());
        assertThat(count("client")).isZero();
        assertThat(count("bank_account")).isZero();
        assertThat(count("bank_transaction")).isZero();
        assignments.cancel(ENTITY, transition, agent);
        mvc.perform(post("/local-validation/v1/seed").header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned"))
            .andExpect(status().isOk());
        assertThat(count("client")).isEqualTo(LocalFixtures.clients(ENTITY).size());
    }

    @Test
    void resetRefusesWithoutConfirmation() throws Exception {
        mvc.perform(post("/local-validation/v1/reset")
                .header(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned")
                .contentType("application/json")
                .content("{\"confirm\":false,\"reason\":\"nope\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("local-operation-refused"));
    }

    @Test
    void localAuditAdapterReadsTheLocalOutbox() {
        UUID clientId = LocalFixtures.ASSIGNED_CLIENT;
        jdbc.update(
            "INSERT INTO client_management.audit_event (event_id, correlation_id, legal_entity_id, actor_id, client_id,"
                + " action, outcome, occurred_at, encryption_key_id, encrypted_change_data)"
                + " VALUES (?,?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID(), "corr-local", ENTITY, "00000000-0000-0000-0000-0000000000a1", clientId,
            "CREATE", "SUCCESS", OffsetDateTime.now(ZoneOffset.UTC), "local-key", new byte[] { 1, 2, 3 });

        var page = new LocalAuditActivityAdapter(jdbc)
            .findClientActivity(ENTITY, clientId, PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).singleElement().satisfies(activity -> {
            assertThat(activity.clientId()).isEqualTo(clientId);
            assertThat(activity.actorId()).isEqualTo("00000000-0000-0000-0000-0000000000a1");
            assertThat(activity.correlationId()).isEqualTo("corr-local");
            assertThat(activity.action().name()).isEqualTo("CREATE");
            assertThat(activity.outcome().name()).isEqualTo("SUCCESS");
        });
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM client_management." + table, Long.class);
        return value == null ? 0L : value;
    }

    private com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalDatabaseGuard guard() {
        return new com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalDatabaseGuard(
            jdbc,
            new com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalConsoleProperties(
                true, "local", SharedDatabase.Container.postgres().getDatabaseName(), "SYNTHETIC-DEMO-ONLY")
        );
    }
}
