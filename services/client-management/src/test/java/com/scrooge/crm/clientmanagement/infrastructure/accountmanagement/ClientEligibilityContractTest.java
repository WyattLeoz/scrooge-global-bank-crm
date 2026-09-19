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

class ClientEligibilityContractTest {

    @Test
    void canonicalContractMatchesTheClientEligibilityOperation() {
        Path contract = contractPath();
        assertThat(contract).isNotNull();
        assertThat(Files.isRegularFile(contract)).isTrue();

        var result = new OpenAPIV3Parser().readLocation(contract.toString(), null, new ParseOptions());
        assertThat(result.getMessages()).isEmpty();

        OpenAPI api = result.getOpenAPI();
        assertThat(api).isNotNull();
        assertThat(api.getOpenapi()).isEqualTo("3.1.1");

        // Verify path and operation
        var pathItem = api.getPaths().get("/internal/v1/client-eligibility-checks");
        assertThat(pathItem).isNotNull();
        var operation = pathItem.getPost();
        assertThat(operation).isNotNull();
        assertThat(operation.getOperationId()).isEqualTo("checkClientEligibility");

        // Verify machine authentication scope
        assertThat(operation.getSecurity()).isNotEmpty();
        assertThat(operation.getSecurity().getFirst().get("bearerAuth"))
            .containsExactly("client-management/internal.access");

        // Verify request body schema
        Schema<?> request = api.getComponents().getSchemas().get("ClientEligibilityCheckRequest");
        assertThat(request).isNotNull();
        assertThat(request.getRequired()).containsExactlyInAnyOrder(
            "clientId", "requestingActorId", "legalEntityId"
        );
        assertThat(request.getProperties().keySet()).containsExactlyInAnyOrderElementsOf(Set.of(
            "clientId", "requestingActorId", "legalEntityId"
        ));

        // Verify response schema
        Schema<?> response = api.getComponents().getSchemas().get("ClientEligibilityCheckResponse");
        assertThat(response).isNotNull();
        assertThat(response.getRequired()).containsExactlyInAnyOrder(
            "eligible", "clientId", "legalEntityId", "checkedAt"
        );
        assertThat(response.getProperties().keySet()).contains(
            "eligible", "clientId", "legalEntityId", "lifecycle", "verificationStatus", "reason", "checkedAt"
        );

        // Strict verification: ZERO PII fields in the eligibility response
        Set<String> forbiddenPiiFields = Set.of(
            "firstName", "lastName", "dateOfBirth", "dob", "gender",
            "email", "phone", "phoneNumber", "address", "city", "state", "country", "postalCode", "nric"
        );
        assertThat(response.getProperties().keySet()).doesNotContainAnyElementsOf(forbiddenPiiFields);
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
