package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejectionRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The Admin-only reads added for the audit trail and the transaction import: an audit event's
 * decrypted before and after values, and import runs with why they failed and what they rejected.
 * Agents are refused, and nothing crosses legal entities.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class AdminAuditAndImportApiIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";
    private static final UUID AGENT_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID ADMIN_ID = UUID.fromString("1f2e3d4c-5b6a-4789-8a9b-0c1d2e3f4a5b");
    private static final String READ = "client-management/clients.read";
    private static final String WRITE = "client-management/clients.write";

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private ActiveAccountQuery activeAccountQuery;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ImportRunRepository runs;

    @Autowired
    private ImportRejectionRepository rejections;

    @BeforeEach
    void signIn() {
        when(authorizationPort.check(any(AuthorizationCheck.class))).thenAnswer(invocation -> {
            AuthorizationCheck check = invocation.getArgument(0);
            boolean admin = check.subject().startsWith("admin");
            return new AuthorizationDecision(true, admin ? ADMIN_ID : AGENT_ID,
                admin ? UserRole.ADMIN : UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now());
        });
    }

    @Test
    void anAdminSeesEachEventInTheAppendixTwoShapeAndTheLookIsAudited() throws Exception {
        String email = "audit-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String phone = "+658" + String.format("%07d", (int) (Math.random() * 10_000_000));
        var created = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(clientJson(email, phone))
            .header("X-CRM-User-Initiated", "true")
            .with(auth("agent-user", WRITE))
            .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        UUID clientId = UUID.fromString(new String(created.getResponse().getContentAsByteArray())
            .replaceAll("(?s).*\"clientId\"\\s*:\\s*\"([0-9a-f-]{36})\".*", "$1"));
        assertThat(mvc.put().uri("/api/v1/clients/{id}", clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(clientJson(email, phone).replace("\"firstName\": \"Lee\"", "\"recordVersion\": 0, \"firstName\": \"Tan\"")
                .replace("10 Marina Boulevard, Tower 2", "12 Marina View"))
            .header("X-CRM-User-Initiated", "true")
            .with(auth("agent-user", WRITE))
            .exchange()).hasStatusOk();
        assertThat(mvc.get().uri("/api/v1/clients/{id}", clientId)
            .with(auth("agent-user", READ))
            .exchange()).hasStatusOk();
        when(activeAccountQuery.hasActiveAccounts(clientId)).thenReturn(false);
        assertThat(mvc.delete().uri("/api/v1/clients/{id}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(auth("agent-user", WRITE))
            .exchange()).hasStatus(HttpStatus.NO_CONTENT);

        // An update lists each changed field by its label, values aligned, as in Appendix 2.
        var update = mvc.get().uri("/api/v1/audit-records/{id}", eventId(clientId, "UPDATE"))
            .with(auth("admin-user", READ))
            .exchange();
        assertThat(update).hasStatusOk();
        assertThat(update).bodyJson().extractingPath("$.operation").asString().isEqualTo("UPDATE");
        assertThat(update).bodyJson().extractingPath("$.attributeName").asString().isEqualTo("First Name|Address");
        assertThat(update).bodyJson().extractingPath("$.beforeValue").asString()
            .isEqualTo("Lee|10 Marina Boulevard, Tower 2");
        assertThat(update).bodyJson().extractingPath("$.afterValue").asString().isEqualTo("Tan|12 Marina View");

        // A create, read or delete names the Client ID, not each field.
        var create = mvc.get().uri("/api/v1/audit-records/{id}", eventId(clientId, "CREATE"))
            .header(CorrelationIdFilter.HEADER, "corr-audit-record-1")
            .with(auth("admin-user", READ))
            .exchange();
        assertThat(create).hasStatusOk();
        assertThat(create).bodyJson().extractingPath("$.operation").asString().isEqualTo("CREATE");
        assertThat(create).bodyJson().extractingPath("$.attributeName").asString().isEqualTo("Client ID");
        assertThat(create).bodyJson().extractingPath("$.beforeValue").asString().isEmpty();
        assertThat(create).bodyJson().extractingPath("$.afterValue").asString().isEqualTo(clientId.toString());
        assertThat(create).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(create).bodyJson().extractingPath("$.agentId").asString().isEqualTo(AGENT_ID.toString());
        assertThat(create.getResponse().getContentAsString()).doesNotContain(email, "1234567D");

        UUID agentRead = jdbc.queryForObject(
            "SELECT event_id FROM audit_event WHERE client_id = ? AND action = 'READ' AND actor_id = ?",
            UUID.class, clientId, AGENT_ID.toString());
        var read = mvc.get().uri("/api/v1/audit-records/{id}", agentRead)
            .with(auth("admin-user", READ))
            .exchange();
        assertThat(read).hasStatusOk();
        assertThat(read).bodyJson().extractingPath("$.operation").asString().isEqualTo("READ");
        assertThat(read).bodyJson().extractingPath("$.attributeName").asString().isEqualTo("Client ID");
        assertThat(read).bodyJson().extractingPath("$.beforeValue").asString().isEqualTo(clientId.toString());
        assertThat(read).bodyJson().extractingPath("$.afterValue").asString().isEqualTo(clientId.toString());

        var delete = mvc.get().uri("/api/v1/audit-records/{id}", eventId(clientId, "DELETE"))
            .with(auth("admin-user", READ))
            .exchange();
        assertThat(delete).hasStatusOk();
        assertThat(delete).bodyJson().extractingPath("$.attributeName").asString().isEqualTo("Client ID");
        assertThat(delete).bodyJson().extractingPath("$.beforeValue").asString().isEqualTo(clientId.toString());
        assertThat(delete).bodyJson().extractingPath("$.afterValue").asString().isEmpty();

        Integer looks = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE client_id = ? AND action = 'READ' AND actor_id = ?",
            Integer.class, clientId, ADMIN_ID.toString());
        assertThat(looks).isEqualTo(4);
    }

    @Test
    void agentsCannotReadAuditRecordsAndOtherEventsAreNotFound() {
        assertThat(mvc.get().uri("/api/v1/audit-records/{id}", UUID.randomUUID())
            .with(auth("agent-user", READ))
            .exchange()).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.get().uri("/api/v1/audit-records/{id}", UUID.randomUUID())
            .with(auth("admin-user", READ))
            .exchange()).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void anAdminSeesImportRunsWithWhyTheyFailedAndWhatTheyRejected() {
        Instant started = Instant.now().minusSeconds(60);
        // Failed on a change-stream page, which only runs of the retired JSON import have.
        ImportRun failed = new ImportRun(SOURCE, ENTITY, started);
        failed.recordChunk(4, 0, 4);
        failed.complete(ImportRunStatus.FAILED, started.plusSeconds(5));
        failed.recordFailure(new ImportFailure(ImportFailure.Stage.SAVE, "INTERNAL_FAILURE",
            "IllegalStateException at ImportPageProcessor.commitPage:88", 1, null));
        failed = runs.saveAndFlush(failed);
        rejections.saveAndFlush(new ImportRejection(failed.runId(), SOURCE, ENTITY, "SIM-1-7",
            "INVALID_MONEY", "amount is not a decimal", null, started.plusSeconds(1)));
        ImportRun elsewhere = runs.saveAndFlush(new ImportRun(SOURCE, "OTHER-ENTITY", started));

        var list = mvc.get().uri("/api/v1/import-runs?size=100").with(auth("admin-user", READ)).exchange();
        assertThat(list).hasStatusOk();
        assertThat(list).bodyJson().extractingPath("$.items[?(@.runId == '" + failed.runId() + "')].status")
            .asArray().containsExactly("FAILED");
        assertThat(list).bodyJson().extractingPath("$.items[?(@.runId == '" + elsewhere.runId() + "')]")
            .asArray().isEmpty();

        var run = mvc.get().uri("/api/v1/import-runs/{id}", failed.runId()).with(auth("admin-user", READ)).exchange();
        assertThat(run).hasStatusOk();
        assertThat(run).bodyJson().extractingPath("$.failure.stage").asString().isEqualTo("SAVE");
        assertThat(run).bodyJson().extractingPath("$.failure.category").asString().isEqualTo("INTERNAL_FAILURE");
        assertThat(run).bodyJson().extractingPath("$.failure.pageIndex").asNumber().isEqualTo(1);
        assertThat(run).bodyJson().extractingPath("$.rejectedCount").asNumber().isEqualTo(4);

        var rejected = mvc.get().uri("/api/v1/import-runs/{id}/rejections", failed.runId())
            .with(auth("admin-user", READ)).exchange();
        assertThat(rejected).hasStatusOk();
        assertThat(rejected).bodyJson().extractingPath("$.items[0].sourceRecordKey").asString().isEqualTo("SIM-1-7");
        assertThat(rejected).bodyJson().extractingPath("$.items[0].reasonCode").asString().isEqualTo("INVALID_MONEY");

        assertThat(mvc.get().uri("/api/v1/import-runs/{id}", elsewhere.runId())
            .with(auth("admin-user", READ)).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/api/v1/import-runs").with(auth("agent-user", READ)).exchange())
            .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.get().uri("/api/v1/import-runs/{id}/rejections", failed.runId())
            .with(auth("agent-user", READ)).exchange()).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void aBankFileRunShowsItsFileItsFailedLineAndRejectionsInLineOrder() {
        Instant started = Instant.now().minusSeconds(120);
        String sha256 = "ab".repeat(32);
        ImportRun imported = ImportRun.startFile(SOURCE, ENTITY, "transactions_2026-11-02T0900.csv",
            "processing/run/transactions_2026-11-02T0900.csv", 2048, started);
        imported.recordFileContent(sha256, "CSV_V1", 9);
        imported.recordChunk(9, 6, 3);
        imported.complete(ImportRunStatus.PARTIALLY_SUCCESSFUL, started.plusSeconds(3));
        imported = runs.saveAndFlush(imported);
        // Saved out of line order, and one without a line, as a JSON stream run would have.
        rejections.saveAndFlush(new ImportRejection(imported.runId(), SOURCE, ENTITY, "BTX-9", "MALFORMED_LINE",
            "line is not a CSV v1 record", 9, null, started.plusSeconds(1)));
        rejections.saveAndFlush(new ImportRejection(imported.runId(), SOURCE, ENTITY, null, "INVALID_FIELD_FORMAT",
            "record field value cannot be read", null, null, started.plusSeconds(1)));
        rejections.saveAndFlush(new ImportRejection(imported.runId(), SOURCE, ENTITY, "BTX-4", "INVALID_MONEY",
            "record value is not a positive fixed-precision number", 4, "amount", started.plusSeconds(2)));

        var run = mvc.get().uri("/api/v1/import-runs/{id}", imported.runId()).with(auth("admin-user", READ)).exchange();
        assertThat(run).hasStatusOk();
        assertThat(run).bodyJson().extractingPath("$.file.name").asString().isEqualTo("transactions_2026-11-02T0900.csv");
        assertThat(run).bodyJson().extractingPath("$.file.sizeBytes").asNumber().isEqualTo(2048);
        assertThat(run).bodyJson().extractingPath("$.file.sha256").asString().isEqualTo(sha256);
        assertThat(run).bodyJson().extractingPath("$.file.format").asString().isEqualTo("CSV_V1");
        assertThat(run).bodyJson().extractingPath("$.file.expectedRecordCount").asNumber().isEqualTo(9);
        assertThat(run).bodyJson().extractingPath("$.failure").isNull();
        // The bucket key is internal and never shown.
        assertThat(run).bodyText().doesNotContain("processing/run/");

        var rejected = mvc.get().uri("/api/v1/import-runs/{id}/rejections", imported.runId())
            .with(auth("admin-user", READ)).exchange();
        assertThat(rejected).hasStatusOk();
        assertThat(rejected).bodyJson().extractingPath("$.items[*].lineNumber").asArray().containsExactly(4, 9, null);
        assertThat(rejected).bodyJson().extractingPath("$.items[0].fieldName").asString().isEqualTo("amount");
        assertThat(rejected).bodyJson().extractingPath("$.items[1].fieldName").isNull();
        assertThat(rejected).bodyJson().extractingPath("$.items[2].reasonCode").asString()
            .isEqualTo("INVALID_FIELD_FORMAT");

        ImportRun refused = ImportRun.startFile(SOURCE, ENTITY, "05-corrupted-encoding.csv",
            "processing/run/05-corrupted-encoding.csv", 852, started);
        refused.recordFileContent("cd".repeat(32), "TEXT", null);
        refused.complete(ImportRunStatus.FAILED, started.plusSeconds(1));
        refused.recordFailure(ImportFailure.ofFile(ImportFailure.Stage.VALIDATE, "INVALID_ENCODING",
            "line 5 is not valid UTF-8", 5));
        refused = runs.saveAndFlush(refused);
        ImportRun skipped = ImportRun.startFile(SOURCE, ENTITY, "transactions_copy.csv",
            "processing/run/transactions_copy.csv", 2048, started);
        skipped.recordFileContent(sha256, "CSV_V1", 9);
        skipped.complete(ImportRunStatus.SKIPPED, started.plusSeconds(1));
        skipped.recordFailure(ImportFailure.ofFile(ImportFailure.Stage.VALIDATE, "DUPLICATE_FILE",
            "same SHA-256 as run " + imported.runId(), null));
        skipped = runs.saveAndFlush(skipped);

        var failedRun = mvc.get().uri("/api/v1/import-runs/{id}", refused.runId()).with(auth("admin-user", READ))
            .exchange();
        assertThat(failedRun).bodyJson().extractingPath("$.failure.stage").asString().isEqualTo("VALIDATE");
        assertThat(failedRun).bodyJson().extractingPath("$.failure.category").asString().isEqualTo("INVALID_ENCODING");
        assertThat(failedRun).bodyJson().extractingPath("$.failure.lineNumber").asNumber().isEqualTo(5);
        assertThat(failedRun).bodyJson().extractingPath("$.failure.pageIndex").isNull();
        assertThat(failedRun).bodyJson().extractingPath("$.file.expectedRecordCount").isNull();

        var skippedRun = mvc.get().uri("/api/v1/import-runs/{id}", skipped.runId()).with(auth("admin-user", READ))
            .exchange();
        assertThat(skippedRun).bodyJson().extractingPath("$.status").asString().isEqualTo("SKIPPED");
        assertThat(skippedRun).bodyJson().extractingPath("$.failure.category").asString().isEqualTo("DUPLICATE_FILE");
        assertThat(skippedRun).bodyJson().extractingPath("$.failure.detail").asString()
            .isEqualTo("same SHA-256 as run " + imported.runId());
        assertThat(skippedRun).bodyJson().extractingPath("$.failure.lineNumber").isNull();

        // A run of the retired JSON change stream, as the previous release wrote it, still reads: it
        // has cursors and no file.
        UUID stream = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO import_run (run_id, source_system, legal_entity_id, cursor_before, cursor_after, started_at,
                completed_at, status, processed_count, accepted_count, rejected_count, expires_at)
            VALUES (?, ?, ?, 'live-1-0', 'live-2-0', ?, ?, 'SUCCEEDED', 1, 1, 0, ?)
            """, stream, SOURCE, ENTITY, java.sql.Timestamp.from(started),
            java.sql.Timestamp.from(started.plusSeconds(1)), java.sql.Timestamp.from(started.plus(ImportRun.RETENTION)));
        var streamRun = mvc.get().uri("/api/v1/import-runs/{id}", stream).with(auth("admin-user", READ)).exchange();
        assertThat(streamRun).hasStatusOk();
        assertThat(streamRun).bodyJson().extractingPath("$.status").asString().isEqualTo("SUCCEEDED");
        assertThat(streamRun).bodyJson().extractingPath("$.file").isNull();
    }

    private UUID eventId(UUID clientId, String action) {
        return jdbc.queryForObject("SELECT event_id FROM audit_event WHERE client_id = ? AND action = ?",
            UUID.class, clientId, action);
    }

    private static String clientJson(String email, String phone) {
        return """
            {
              "firstName": "Lee",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "%s",
              "phoneNumber": "%s",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S1234567D"
            }
            """.formatted(email, phone);
    }

    private static RequestPostProcessor auth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(subject, "jti-" + subject, Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client", Set.of(scope)),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }
}
