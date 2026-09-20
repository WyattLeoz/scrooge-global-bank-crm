package com.scrooge.crm.clientmanagement.infrastructure.accountmanagement;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClientReservationContractTest {

    private static final Set<String> FORBIDDEN_PII_FIELDS = Set.of(
        "firstName", "lastName", "dateOfBirth", "dob", "gender",
        "email", "phone", "phoneNumber", "address", "city", "state", "country", "postalCode", "nric"
    );

    @Test
    void canonicalContractMatchesLifecycleReservationOperations() {
        Path contract = contractPath();
        assertThat(contract).isNotNull();
        assertThat(Files.isRegularFile(contract)).isTrue();

        var result = new OpenAPIV3Parser().readLocation(contract.toString(), null, new ParseOptions());
        assertThat(result.getMessages()).isEmpty();

        OpenAPI api = result.getOpenAPI();
        assertThat(api).isNotNull();
        assertThat(api.getOpenapi()).isEqualTo("3.1.1");

        // 1. Verify Acquire Reservation Operation
        var acquirePath = api.getPaths().get("/internal/v1/client-lifecycle-reservations");
        assertThat(acquirePath).isNotNull();
        var acquireOp = acquirePath.getPost();
        assertThat(acquireOp).isNotNull();
        assertThat(acquireOp.getOperationId()).isEqualTo("acquireLifecycleReservation");
        assertThat(acquireOp.getSecurity().getFirst().get("bearerAuth"))
            .containsExactly("client-management/internal.access");

        // 2. Verify Commit Reservation Operation
        var commitPath = api.getPaths().get("/internal/v1/client-lifecycle-reservations/{reservationId}/commit");
        assertThat(commitPath).isNotNull();
        var commitOp = commitPath.getPost();
        assertThat(commitOp).isNotNull();
        assertThat(commitOp.getOperationId()).isEqualTo("commitLifecycleReservation");
        assertThat(commitOp.getSecurity().getFirst().get("bearerAuth"))
            .containsExactly("client-management/internal.access");

        // 3. Verify Release Reservation Operation
        var releasePath = api.getPaths().get("/internal/v1/client-lifecycle-reservations/{reservationId}/release");
        assertThat(releasePath).isNotNull();
        var releaseOp = releasePath.getPost();
        assertThat(releaseOp).isNotNull();
        assertThat(releaseOp.getOperationId()).isEqualTo("releaseLifecycleReservation");
        assertThat(releaseOp.getSecurity().getFirst().get("bearerAuth"))
            .containsExactly("client-management/internal.access");

        // 4. Verify Schemas
        Schema<?> acquireSchema = api.getComponents().getSchemas().get("AcquireReservationRequest");
        assertThat(acquireSchema).isNotNull();
        assertThat(acquireSchema.getRequired()).containsExactlyInAnyOrder(
            "clientId", "requestingActorId", "legalEntityId"
        );
        assertThat(acquireSchema.getProperties().keySet()).doesNotContainAnyElementsOf(FORBIDDEN_PII_FIELDS);

        Schema<?> responseSchema = api.getComponents().getSchemas().get("ReservationResponse");
        assertThat(responseSchema).isNotNull();
        assertThat(responseSchema.getRequired()).containsExactlyInAnyOrder(
            "reservationId", "clientId", "legalEntityId", "status", "expiresAt", "createdAt"
        );
        assertThat(responseSchema.getProperties().keySet()).doesNotContainAnyElementsOf(FORBIDDEN_PII_FIELDS);

        Schema<?> releaseSchema = api.getComponents().getSchemas().get("ReleaseReservationRequest");
        assertThat(releaseSchema).isNotNull();
        assertThat(releaseSchema.getProperties().keySet()).doesNotContainAnyElementsOf(FORBIDDEN_PII_FIELDS);
    }

    private Path contractPath() {
        Path serviceDirectory = Path.of("").toAbsolutePath();
        Path candidate = serviceDirectory.resolve("openapi").resolve("client-management-v1.json");
        if (Files.isRegularFile(candidate)) {
            return candidate;
        }
        Path parentCandidate = serviceDirectory.resolve("services").resolve("client-management")
            .resolve("openapi").resolve("client-management-v1.json");
        if (Files.isRegularFile(parentCandidate)) {
            return parentCandidate;
        }
        return null;
    }
}
