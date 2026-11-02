package com.scrooge.crm.clientmanagement.infrastructure.accountmanagement;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClientAccessDecisionContractTest {

    @Test
    void canonicalContractDefinesMachineAuthenticatedZeroPiiAccessDecisions() {
        Path contract = contractPath();
        assertThat(contract).isNotNull();
        var result = new OpenAPIV3Parser().readLocation(contract.toString(), null, new ParseOptions());
        assertThat(result.getMessages()).isEmpty();

        var api = result.getOpenAPI();
        var operation = api.getPaths().get("/internal/v1/client-access-decisions").getPost();
        assertThat(operation.getOperationId()).isEqualTo("decideClientAccess");
        assertThat(operation.getSecurity().getFirst().get("bearerAuth"))
            .containsExactly("client-management/internal.access");

        var request = api.getComponents().getSchemas().get("ClientAccessDecisionRequest");
        assertThat(request.getRequired()).containsExactlyInAnyOrder(
            "clientId", "requestingActorId", "legalEntityId", "action"
        );
        Schema<?> action = (Schema<?>) request.getProperties().get("action");
        // Phase 3 added the three transaction read actions to the shared access-decision vocabulary;
        // Outreach asks for RECORD_OUTREACH and READ_OUTREACH_HISTORY.
        assertThat(action.getEnum()).extracting(Object::toString)
            .containsExactlyInAnyOrder(
                "READ_ACCOUNTS", "DELETE_ACCOUNT", "RECORD_OUTREACH", "READ_OUTREACH_HISTORY",
                "READ_CLIENT_TRANSACTIONS", "READ_ACCOUNT_TRANSACTIONS", "READ_TRANSACTION");

        var response = api.getComponents().getSchemas().get("ClientAccessDecisionResponse");
        assertThat(response.getProperties().keySet()).containsExactlyInAnyOrder(
            "allowed", "clientId", "legalEntityId", "action", "reason", "checkedAt"
        );
        assertThat(response.getProperties().keySet()).doesNotContainAnyElementsOf(Set.of(
            "firstName", "lastName", "dateOfBirth", "email", "phoneNumber", "address", "postalCode"
        ));
    }

    private Path contractPath() {
        Path serviceDirectory = Path.of("").toAbsolutePath();
        Path candidate = serviceDirectory.resolve("openapi").resolve("client-management-v1.json");
        if (Files.isRegularFile(candidate)) {
            return candidate;
        }
        Path parentCandidate = serviceDirectory.resolve("services").resolve("client-management")
            .resolve("openapi").resolve("client-management-v1.json");
        return Files.isRegularFile(parentCandidate) ? parentCandidate : null;
    }
}
