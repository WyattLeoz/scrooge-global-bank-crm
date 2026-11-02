package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Pins the security and disclosure-sensitive parts of the shared audit contract. */
class SharedAuditContractTest {

    private static final Path CONTRACT = Path.of("openapi/user-management-v1.yaml");

    @Test
    void ingestionContractHasApprovedStatusesAndCannotRepresentSourceOrPlaintextPayload() {
        OpenAPI api = api();
        var operation = api.getPaths().get("/internal/v1/audit-events").getPost();
        Schema<?> request = api.getComponents().getSchemas().get("IngestAuditEventRequest");

        assertThat(operation.getResponses().keySet())
                .containsExactlyInAnyOrder("201", "200", "400", "401", "403", "409", "429", "503");
        assertThat(operation.getExtensions()).containsEntry(
                "x-required-scope", "user-management/audit-events.write");
        assertThat(request.getProperties()).doesNotContainKeys("sourceService", "payload", "plaintextPayload");
        assertThat(Set.copyOf(request.getRequired())).contains(
                "schemaVersion", "eventId", "idempotencyKey", "legalEntityId", "correlationId", "actorId", "action",
                "outcome", "occurredAt");
    }

    @Test
    void ingestionAndReadAcceptAPartiallySuccessfulOutcome() {
        var schemas = api().getComponents().getSchemas();
        for (String name : new String[] {"IngestAuditEventRequest", "AuditEventResponse"}) {
            Schema<?> outcome = (Schema<?>) schemas.get(name).getProperties().get("outcome");
            assertThat(outcome.getEnum()).map(String::valueOf)
                    .containsExactlyInAnyOrder("SUCCEEDED", "DENIED", "FAILED", "PARTIALLY_SUCCESSFUL");
        }
    }

    @Test
    void safeReadSchemaExcludesPayloadAndDigest() {
        Schema<?> response = api().getComponents().getSchemas().get("AuditEventResponse");
        assertThat(response.getProperties())
                .doesNotContainKeys("payload", "encryptedPayload", "ciphertext", "contentDigest");
    }

    @Test
    void canonicalFixturesNeverClaimTheirSourceOrContainPlaintext() throws IOException {
        for (String fixture : new String[] {"account-created.json", "client-updated.json",
                "import-run-partially-successful.json"}) {
            String json = Files.readString(Path.of("src/test/resources/contracts/audit", fixture));
            assertThat(json).doesNotContain("sourceService", "plaintext", "contentDigest");
        }
    }

    private static OpenAPI api() {
        ParseOptions options = new ParseOptions();
        options.setResolve(false);
        return new OpenAPIParser().readLocation(CONTRACT.toUri().toString(), null, options).getOpenAPI();
    }
}
