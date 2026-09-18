package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;

class UserManagementContractTest {

    @Test
    void canonicalContractMatchesTheBoundAuthorizationOperation() {
        Path contract = contractPath();
        var result = new OpenAPIV3Parser().readLocation(contract.toString(), null, new ParseOptions());

        assertThat(result.getMessages()).isEmpty();
        OpenAPI api = result.getOpenAPI();
        var operation = api.getPaths().get("/internal/v1/authorization-checks").getPost();
        assertThat(operation.getOperationId()).isEqualTo("checkAuthorization");
        assertThat(operation.getSecurity().getFirst().get("machineBearer"))
            .containsExactly("user-management/authorization.check");

        Schema<?> request = api.getComponents().getSchemas().get("AuthorizationCheckRequest");
        assertThat(request.getRequired()).containsExactlyInAnyOrder(
            "subject", "originJti", "authTime", "activityEligible", "userInitiated"
        );
        assertThat(request.getProperties().keySet()).containsExactlyInAnyOrderElementsOf(Set.of(
            "subject", "originJti", "authTime", "activityEligible", "userInitiated"
        ));

        Schema<?> response = api.getComponents().getSchemas().get("AuthorizationCheckResponse");
        assertThat(response.getRequired()).contains("granted", "checkedAt");
        assertThat(response.getProperties().keySet()).contains(
            "granted", "userId", "role", "accountStatus", "denialReason", "checkedAt"
        );
    }

    private Path contractPath() {
        Path serviceDirectory = Path.of("").toAbsolutePath();
        Path openApiCandidate = serviceDirectory.resolve("openapi").resolve("user-management-v1.yaml");
        if (Files.isRegularFile(openApiCandidate)) {
            return openApiCandidate;
        }
        Path rootCandidate = serviceDirectory.resolve("user-management-v1.yaml");
        if (Files.isRegularFile(rootCandidate)) {
            return rootCandidate;
        }
        Path repositoryCandidate = serviceDirectory.resolve("..").resolve("..")
            .resolve("user-management-v1.yaml").normalize();
        if (Files.isRegularFile(repositoryCandidate)) {
            return repositoryCandidate;
        }
        assertThat(openApiCandidate).isRegularFile();
        return openApiCandidate;
    }
}
