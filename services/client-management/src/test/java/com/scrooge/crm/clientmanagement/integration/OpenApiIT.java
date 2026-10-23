package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.Locale;
import java.util.stream.Collectors;
import com.scrooge.crm.clientmanagement.infrastructure.config.ApplicationRouteCoverage;
import io.swagger.v3.parser.OpenAPIV3Parser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class OpenApiIT {

    private final MockMvcTester mvc;
    private final RequestMappingHandlerMapping mappings;
    private final ObjectMapper objectMapper;

    @Autowired
    OpenApiIT(
        MockMvcTester mvc,
        @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings,
        ObjectMapper objectMapper
    ) {
        this.mvc = mvc;
        this.mappings = mappings;
        this.objectMapper = objectMapper;
    }

    @Test
    void regeneratePublishedContractWhenRequested() throws Exception {
        assumeTrue(Boolean.getBoolean("crm.regenerate-openapi"));
        JsonNode generated = objectMapper.readTree(mvc.get().uri("/v3/api-docs").exchange()
            .getResponse().getContentAsString());
        ((tools.jackson.databind.node.ObjectNode) generated).put("openapi", "3.1.1");
        ((tools.jackson.databind.node.ObjectNode) generated.path("components")).set("examples",
            objectMapper.readTree(Files.readString(Path.of("openapi/client-management-examples-v1.json"))));
        Files.writeString(Path.of("openapi/client-management-v1.json"),
            objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(generated) + "\n");
    }

    @Test
    void swaggerUiAndMachineReadableContractsAreAvailableInTest() throws Exception {
        var jsonResult = mvc.get().uri("/v3/api-docs").exchange();
        var yamlResult = mvc.get().uri("/v3/api-docs.yaml").exchange();
        var publicResult = mvc.get().uri("/v3/api-docs/public").exchange();
        var internalResult = mvc.get().uri("/v3/api-docs/internal").exchange();
        var swaggerResult = mvc.get().uri("/swagger-ui.html").exchange();

        assertThat(jsonResult).hasStatusOk();
        assertThat(jsonResult).bodyJson().extractingPath("$.openapi").asString().startsWith("3.1.");
        assertThat(jsonResult).bodyJson().extractingPath("$.components.securitySchemes.bearerAuth.scheme")
            .asString().isEqualTo("bearer");
        assertThat(jsonResult).bodyJson().extractingPath("$.components.schemas.Problem").isNotNull();
        assertThat(yamlResult).hasStatusOk();
        assertThat(yamlResult.getResponse().getContentAsString()).contains("openapi: 3.1.");
        assertThat(publicResult).hasStatusOk();
        assertThat(internalResult).hasStatusOk();
        assertThat(swaggerResult).hasStatus(HttpStatus.FOUND);
        assertThat(swaggerResult).hasRedirectedUrl("/swagger-ui/index.html");
    }

    @Test
    void runningContractCoversEveryApplicationMapping() throws Exception {
        JsonNode contract = objectMapper.readTree(mvc.get().uri("/v3/api-docs").exchange()
            .getResponse().getContentAsString());
        Set<String> documented = contract.path("paths").properties().stream()
            .flatMap(path -> path.getValue().properties().stream()
                .filter(operation -> Set.of("get", "post", "put", "patch", "delete").contains(operation.getKey()))
                .map(operation -> operation.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey()))
            .collect(Collectors.toUnmodifiableSet());
        Set<String> application = mappings.getHandlerMethods().keySet().stream()
            .flatMap(mapping -> mapping.getPatternValues().stream()
                .filter(path -> path.startsWith("/api/") || path.startsWith("/internal/"))
                .flatMap(path -> mapping.getMethodsCondition().getMethods().stream()
                    .map(method -> method.name() + " " + path)))
            .collect(Collectors.toUnmodifiableSet());

        assertThat(ApplicationRouteCoverage.undocumented(application, documented)).isEmpty();
    }

    @Test
    void publishedAndRunningSnapshotContractDescribeExactRoutesScopeAndMinimalFields() throws Exception {
        var running = objectMapper.readTree(mvc.get().uri("/v3/api-docs").exchange().getResponse().getContentAsString());
        var published = objectMapper.readTree(Files.readString(Path.of("openapi/client-management-v1.json")));
        String base = "/internal/v1/outreach-client-snapshots";
        for (var contract : java.util.List.of(running, published)) {
            for (var route : java.util.Map.of(base, "post", base + "/{snapshotId}", "get",
                    base + "/{snapshotId}/clients", "get").entrySet()) {
                var operation = contract.path("paths").path(route.getKey()).path(route.getValue());
                assertThat(operation.path("security").get(0).path("bearerAuth").get(0).asString())
                        .isEqualTo("client-management/outreach-facts.read");
                assertThat(operation.path("responses").has("410")).isTrue();
                assertThat(operation.path("responses").has("503")).isTrue();
            }
            assertThat(contract.path("paths").path(base).path("post").path("responses").has("201")).isTrue();
            var facts = contract.path("components").path("schemas").path("OutreachClientFacts");
            assertThat(facts.path("properties").propertyNames()).containsExactlyInAnyOrder("clientId", "legalEntityId",
                    "owningAgentId", "displayName", "dateOfBirth", "relationshipStart", "clientLifecycle",
                    "verificationStatus", "accountTypes", "activeAccountCount", "totalInitialDeposit");
            assertThat(facts.path("properties").path("totalInitialDeposit").path("type").asString()).isEqualTo("string");
            assertThat(facts.path("required").size()).isEqualTo(11);
        }
    }

    @Test
    void versionControlledConsumerArtifactContainsClientCreationRoute() throws Exception {
        Path artifactPath = Path.of("openapi/client-management-v1.json");
        JsonNode artifact = objectMapper.readTree(Files.readString(artifactPath));
        var parsed = new OpenAPIV3Parser().readLocation(artifactPath.toString(), null, null);

        assertThat(parsed.getMessages()).isEmpty();
        assertThat(parsed.getOpenAPI()).isNotNull();
        assertThat(artifact.path("openapi").asString()).isEqualTo("3.1.1");
        assertThat(artifact.path("paths").has("/api/v1/clients")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients").has("post")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients").has("get")).isTrue();
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}").has("get")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}").has("put")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}").has("delete")).isTrue();
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}/verify")).isFalse();
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}/verification-evidence")).isFalse();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/verification-reviews").has("post")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/verification-reviews").has("get")).isTrue();
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}/activity")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/activity").has("get")).isTrue();
        // Phase 2: the consolidated Account routes are part of the implemented surface.
        assertThat(artifact.path("paths").has("/api/v1/accounts")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/accounts").has("post")).isTrue();
        assertThat(artifact.path("paths").has("/api/v1/accounts/{accountId}")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/accounts/{accountId}").has("get")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/accounts/{accountId}").has("delete")).isTrue();
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}/accounts")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/accounts").has("get")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("CreateAccountRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("AccountResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("AccountPageResponse")).isTrue();
        // Phase 3: the three read-only transaction routes are part of the implemented surface and
        // expose no write operation.
        assertThat(artifact.path("paths").has("/api/v1/clients/{clientId}/transactions")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/transactions").has("get")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/clients/{clientId}/transactions").has("post")).isFalse();
        assertThat(artifact.path("paths").has("/api/v1/accounts/{accountId}/transactions")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/accounts/{accountId}/transactions").has("get")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/accounts/{accountId}/transactions").has("post")).isFalse();
        assertThat(artifact.path("paths").has("/api/v1/transactions/{transactionId}")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/transactions/{transactionId}").has("get")).isTrue();
        assertThat(artifact.path("paths").path("/api/v1/transactions/{transactionId}").has("put")).isFalse();
        assertThat(artifact.path("paths").path("/api/v1/transactions/{transactionId}").has("delete")).isFalse();
        assertThat(artifact.path("components").path("schemas").has("TransactionResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("TransactionPageResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("TransactionPageMetadata")).isTrue();
        assertThat(artifact.path("components").path("securitySchemes").has("bearerAuth")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("Problem")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("CreateClientRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("UpdateClientRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("SubmitVerificationReviewRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientPageResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").path("ClientPageResponse").path("required")).isNotEmpty();
        assertThat(artifact.path("components").path("schemas").has("ClientActivityPageResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientActivityResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("PageMetadata")).isTrue();
        assertThat(artifact.path("paths").has("/internal/v1/client-eligibility-checks")).isTrue();
        assertThat(artifact.path("paths").path("/internal/v1/client-eligibility-checks").has("post")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientEligibilityCheckRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientEligibilityCheckResponse")).isTrue();
        assertThat(artifact.path("paths").has("/internal/v1/client-access-decisions")).isTrue();
        assertThat(artifact.path("paths").path("/internal/v1/client-access-decisions").has("post")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientAccessDecisionRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ClientAccessDecisionResponse")).isTrue();
        assertThat(artifact.path("paths").has("/internal/v1/client-lifecycle-reservations")).isTrue();
        assertThat(artifact.path("paths").path("/internal/v1/client-lifecycle-reservations").has("post")).isTrue();
        assertThat(artifact.path("paths").has("/internal/v1/client-lifecycle-reservations/{reservationId}/commit")).isTrue();
        assertThat(artifact.path("paths").path("/internal/v1/client-lifecycle-reservations/{reservationId}/commit").has("post")).isTrue();
        assertThat(artifact.path("paths").has("/internal/v1/client-lifecycle-reservations/{reservationId}/release")).isTrue();
        assertThat(artifact.path("paths").path("/internal/v1/client-lifecycle-reservations/{reservationId}/release").has("post")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("AcquireReservationRequest")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ReservationResponse")).isTrue();
        assertThat(artifact.path("components").path("schemas").has("ReleaseReservationRequest")).isTrue();
        assertThat(artifact.path("components").has("examples")).isTrue();
        assertThat(artifact.path("components").path("examples").has("ValidationErrorProblem")).isTrue();
        assertThat(artifact.path("components").path("examples").has("UniquenessConflictProblem")).isTrue();
        assertThat(artifact.path("components").path("examples").has("StaleVersionConflictProblem")).isTrue();
        assertThat(artifact.path("components").path("examples").has("DependencyUnavailableProblem")).isTrue();
    }
}
