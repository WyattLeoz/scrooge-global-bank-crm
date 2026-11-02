package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Proves the import audit envelope carries only actor, action, outcome, run correlation, reason
 * category, and instant, maps a partial run onto the owner's closed outcome vocabulary, and never
 * includes an amount, description, token, or raw payload.
 */
class UserManagementImportAuditAdapterTest {

    private static final String INGEST_URL = "https://users.test/internal/v1/audit-events";
    private static final UUID EVENT_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final Instant OCCURRED_AT = Instant.parse("2026-10-11T00:00:00Z");

    @Test
    void sendsAMetadataOnlyImportRunEnvelope() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "66666666-6666-4666-8666-666666666666",
                  "idempotencyKey": "import-run:77777777-7777-4777-8777-777777777777:completed",
                  "legalEntityId": "SG-TEST-ENTITY",
                  "correlationId": "import:77777777-7777-4777-8777-777777777777",
                  "actorId": "SYSTEM",
                  "action": "TRANSACTION_IMPORT_COMPLETED",
                  "outcome": "FAILED",
                  "reasonCode": "PARTIALLY_SUCCESSFUL",
                  "occurredAt": "2026-10-11T00:00:00Z",
                  "sanitizedPayload": "{\\\"processedCount\\\":3}"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(partialRunEvent(), "SG-TEST-ENTITY");

        fixture.server.verify();
    }

    @Test
    void sendsACursorResetEnvelopeWithItsReason() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "66666666-6666-4666-8666-666666666666",
                  "idempotencyKey": "reset-op-1",
                  "legalEntityId": "SG-TEST-ENTITY",
                  "correlationId": "corr-1",
                  "actorId": "operator-1",
                  "action": "TRANSACTION_IMPORT_CURSOR_RESET",
                  "outcome": "SUCCEEDED",
                  "reasonCode": "OPERATOR_REQUEST",
                  "occurredAt": "2026-10-11T00:00:00Z",
                  "sanitizedPayload": "{\\\"reason\\\":\\\"operator rewind for investigation\\\"}"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(cursorResetEvent(), "SG-TEST-ENTITY");

        fixture.server.verify();
    }

    @Test
    void sendsASkippedDuplicateFileAsSucceededWithItsReason() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "66666666-6666-4666-8666-666666666666",
                  "idempotencyKey": "import-run:77777777-7777-4777-8777-777777777777:completed",
                  "legalEntityId": "SG-TEST-ENTITY",
                  "correlationId": "import:77777777-7777-4777-8777-777777777777",
                  "actorId": "SYSTEM",
                  "action": "TRANSACTION_IMPORT_COMPLETED",
                  "outcome": "SUCCEEDED",
                  "reasonCode": "DUPLICATE_FILE",
                  "occurredAt": "2026-10-11T00:00:00Z",
                  "sanitizedPayload": "{\\\"processedCount\\\":0}"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(new ImportAuditOutbox(EVENT_ID,
            "import-run:77777777-7777-4777-8777-777777777777:completed",
            "import:77777777-7777-4777-8777-777777777777", "SYSTEM",
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            ImportAuditAction.TRANSACTION_IMPORT_COMPLETED, ImportAuditOutcome.SKIPPED, "DUPLICATE_FILE",
            OCCURRED_AT, "{\"processedCount\":0}"), "SG-TEST-ENTITY");

        fixture.server.verify();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(nullValues = "NULL", value = {
        "SUCCEEDED, NULL, SUCCEEDED, NULL",
        "SKIPPED, DUPLICATE_FILE, SUCCEEDED, DUPLICATE_FILE",
        "SKIPPED, NULL, SUCCEEDED, SKIPPED",
        "PARTIALLY_SUCCESSFUL, NULL, FAILED, PARTIALLY_SUCCESSFUL",
        "FAILED, INVALID_HEADER, FAILED, INVALID_HEADER",
        "DENIED, OPERATOR_REQUEST, DENIED, OPERATOR_REQUEST"
    })
    void mapsEveryLocalOutcomeOntoTheSharedVocabulary(String local, String category, String outcome, String reason) {
        org.assertj.core.api.Assertions.assertThat(UserManagementImportAuditAdapter.canonicalOutcome(local))
            .isEqualTo(outcome).isIn("SUCCEEDED", "DENIED", "FAILED");
        org.assertj.core.api.Assertions.assertThat(UserManagementImportAuditAdapter.canonicalReason(local, category))
            .isEqualTo(reason);
    }

    @Test
    void classifiesTransportFailureAsRetryable() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(request -> {
            throw new java.io.IOException("connection reset");
        });

        assertThatThrownBy(() -> fixture.adapter.deliver(partialRunEvent(), "SG-TEST-ENTITY"))
            .isInstanceOf(AuditStoreException.class);
    }

    private static ImportAuditOutbox partialRunEvent() {
        return new ImportAuditOutbox(EVENT_ID, "import-run:77777777-7777-4777-8777-777777777777:completed",
            "import:77777777-7777-4777-8777-777777777777", "SYSTEM",
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            ImportAuditAction.TRANSACTION_IMPORT_COMPLETED, ImportAuditOutcome.PARTIALLY_SUCCESSFUL, null,
            OCCURRED_AT, "{\"processedCount\":3}");
    }

    private static ImportAuditOutbox cursorResetEvent() {
        return new ImportAuditOutbox(EVENT_ID, "reset-op-1", "corr-1", "operator-1", null,
            ImportAuditAction.TRANSACTION_IMPORT_CURSOR_RESET, ImportAuditOutcome.SUCCEEDED,
            "OPERATOR_REQUEST", OCCURRED_AT, "{\"reason\":\"operator rewind for investigation\"}");
    }

    private static Fixture fixture() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://users.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Fixture(new UserManagementImportAuditAdapter(builder.build()), server);
    }

    private record Fixture(UserManagementImportAuditAdapter adapter, MockRestServiceServer server) {
    }
}
