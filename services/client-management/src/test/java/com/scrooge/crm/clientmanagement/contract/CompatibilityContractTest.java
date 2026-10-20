package com.scrooge.crm.clientmanagement.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Phase 0 frozen compatibility baseline.
 *
 * <p>The published {@code openapi/client-management-v1.json} is the artifact generated from the
 * running application (see README.md). This phase therefore freezes the target surface in a
 * separate, hand-authored forward contract, {@code openapi/client-management-forward-v1.yaml},
 * and proves by deep semantic comparison that its Account operations match the canonical
 * {@code account-management.yaml} contract exactly (paths, scopes, status codes, required
 * headers, pagination, money rules, and required schema fields), and that its transaction
 * operations are read-only and obey the approved collection and money rules.
 *
 * <p>These tests are Docker-free and run under Surefire.
 */
class CompatibilityContractTest {

    private static final Path FIXTURE_DIR = Path.of("src", "test", "resources", "contracts", "compatibility");
    private static final Path ACCOUNT_CONTRACT = Path.of("openapi", "legacy", "account-management.yaml");
    private static final Path FORWARD_CONTRACT = Path.of("openapi", "client-management-forward-v1.yaml");
    private static final Path GENERATED_CONTRACT = Path.of("openapi", "client-management-v1.json");

    private static final List<String> ACCOUNT_ROUTES = List.of(
        "/api/v1/accounts",
        "/api/v1/accounts/{accountId}",
        "/api/v1/clients/{clientId}/accounts");
    private static final List<String> TRANSACTION_COLLECTION_ROUTES = List.of(
        "/api/v1/clients/{clientId}/transactions",
        "/api/v1/accounts/{accountId}/transactions");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void compatibilityFixturesParseAndCarryRequiredStructure() throws Exception {
        JsonNode accountInventory = readFixture("account-route-inventory.json");
        JsonNode accountExamples = readFixture("account-examples.json");
        JsonNode transactionOps = readFixture("transaction-read-operations.json");
        JsonNode transactionExamples = readFixture("transaction-read-examples.json");

        assertThat(accountInventory.path("publicRoutes")).hasSize(4);
        assertThat(accountInventory.path("parameterConstraints").path("IdempotencyKey").path("maxLength").asInt())
            .isEqualTo(128);
        assertThat(accountExamples.path("accountResponse").path("accountId").asString()).isNotBlank();
        assertThat(accountExamples.path("problems")).isNotEmpty();
        assertThat(transactionOps.path("publicRoutes")).hasSize(3);
        assertThat(transactionOps.path("writeOperationsProhibited").asBoolean()).isTrue();
        assertThat(transactionExamples.path("list").path("items")).isNotEmpty();
        assertThat(transactionExamples.path("detail").path("transactionId").asString()).isNotBlank();
        assertThat(transactionExamples.path("invalidRange").path("status").asInt()).isEqualTo(400);
        assertThat(transactionExamples.path("inaccessible").path("status").asInt()).isEqualTo(404);
        assertThat(transactionExamples.path("dependencyUnavailable").path("status").asInt()).isEqualTo(503);
        assertThat(readFixtureText("client-management-v1.sha256")).matches("[0-9a-f]{64}");
    }

    @Test
    void forwardContractParsesAsOpenApiWithoutDiagnostics() {
        var options = new io.swagger.v3.parser.core.models.ParseOptions();
        options.setResolve(true);
        var result = new io.swagger.v3.parser.OpenAPIV3Parser()
            .readLocation(FORWARD_CONTRACT.toString(), null, options);

        assertThat(result.getOpenAPI()).isNotNull();
        assertThat(result.getMessages()).isEmpty();
    }

    @Test
    void frozenInventoryMatchesCanonicalAccountContractExactly() throws Exception {
        assertThat(ACCOUNT_CONTRACT).exists();
        Map<String, Object> canonical = loadYaml(ACCOUNT_CONTRACT);
        Map<String, Object> paths = asMap(canonical.get("paths"));

        Set<String> canonicalPublic = new TreeSet<>();
        paths.forEach((path, operations) -> {
            if (path.startsWith("/api/")) {
                asMap(operations).forEach((method, ignored) -> {
                    if (isHttpMethod(method)) {
                        canonicalPublic.add(method.toUpperCase() + " " + path);
                    }
                });
            }
        });

        JsonNode inventory = readFixture("account-route-inventory.json");
        Set<String> frozen = new TreeSet<>();
        for (JsonNode route : inventory.path("publicRoutes")) {
            String method = route.path("method").asString();
            String path = route.path("path").asString();
            frozen.add(method + " " + path);

            Map<String, Object> operation = operation(canonical, path, method);
            assertThat(operation).as("canonical operation for %s %s", method, path).isNotNull();
            assertThat(firstScope(operation)).isEqualTo(route.path("scope").asString());
            assertThat(responseCodes(operation)).containsExactlyInAnyOrderElementsOf(fixtureStatusCodes(route));
        }

        assertThat(frozen).containsExactlyInAnyOrderElementsOf(canonicalPublic);
    }

    @Test
    void forwardContractAccountOperationsAreSemanticallyIdenticalToCanonical() throws Exception {
        Map<String, Object> canonical = loadYaml(ACCOUNT_CONTRACT);
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);

        // The preserved legacy contract documents the former transaction-reference conflict.
        // The approved combined design removes that one response because account deletion is a
        // local soft delete and historical transactions remain readable.
        asMap(operation(canonical, "/api/v1/accounts/{accountId}", "delete").get("responses")).remove("409");

        Map<String, Object> canonicalSecurity = securityScheme(canonical, "cognitoAccessToken");
        Map<String, Object> forwardSecurity = securityScheme(forward, "cognitoAccessToken");
        Map<String, Object> expectedSecurity = resolvedBehavioralView(canonical, canonicalSecurity);
        Map<String, Object> expectedScopes = asMap(authorizationCodeFlow(expectedSecurity).get("scopes"));
        expectedScopes.put("client-management/clients.read", "Read assigned Client Management resources");
        assertThat(resolvedBehavioralView(forward, forwardSecurity))
            .as("complete OAuth2 scheme with only the approved transaction-scope addition")
            .isEqualTo(expectedSecurity);

        for (String path : ACCOUNT_ROUTES) {
            Map<String, Object> canonicalPath = asMap(asMap(canonical.get("paths")).get(path));
            Map<String, Object> forwardPath = asMap(asMap(forward.get("paths")).get(path));
            assertThat(forwardPath).as("forward path %s", path).isNotNull();
            assertThat(resolvedBehavioralView(forward, forwardPath))
                .as("complete resolved behavioral contract for path %s", path)
                .isEqualTo(resolvedBehavioralView(canonical, canonicalPath));

            for (String method : List.of("get", "post", "delete")) {
                Map<String, Object> canonicalOperation = asMap(canonicalPath.get(method));
                if (canonicalOperation == null) {
                    continue;
                }
                Map<String, Object> forwardOperation = asMap(forwardPath.get(method));
                assertThat(forwardOperation).as("forward operation %s %s", method, path).isNotNull();

                assertThat(firstScope(forwardOperation))
                    .as("scope for %s %s", method, path)
                    .isEqualTo(firstScope(canonicalOperation));
                assertThat(responseCodes(forwardOperation))
                    .as("status codes for %s %s", method, path)
                    .containsExactlyInAnyOrderElementsOf(responseCodes(canonicalOperation));
                assertThat(resolvedBehavioralView(forward, forwardOperation))
                    .as("complete behavioral contract for %s %s", method, path)
                    .isEqualTo(resolvedBehavioralView(canonical, canonicalOperation));
            }
        }
        assertThat(responseCodes(operation(forward, "/api/v1/accounts/{accountId}", "delete")))
            .doesNotContain(409);
    }

    @Test
    void forwardContractPreservesAccountSchemaConstraints() throws Exception {
        Map<String, Object> canonical = loadYaml(ACCOUNT_CONTRACT);
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);

        Map<String, Object> canonicalCreate = asMap(schema(canonical, "CreateAccount"));
        Map<String, Object> forwardCreate = asMap(schema(forward, "CreateAccount"));
        assertThat(forwardCreate.get("required")).isEqualTo(canonicalCreate.get("required"));
        assertThat(forwardCreate.get("additionalProperties")).isEqualTo(canonicalCreate.get("additionalProperties"));
        assertThat(asMap(forwardCreate.get("properties")).keySet())
            .containsExactlyInAnyOrderElementsOf(asMap(canonicalCreate.get("properties")).keySet());

        Map<String, Object> canonicalMoney =
            asMap(asMap(canonicalCreate.get("properties")).get("initialDeposit"));
        Map<String, Object> forwardMoney = asMap(asMap(forwardCreate.get("properties")).get("initialDeposit"));
        assertThat(forwardMoney.get("minimum")).isEqualTo(canonicalMoney.get("minimum"));
        assertThat(forwardMoney.get("multipleOf")).isEqualTo(canonicalMoney.get("multipleOf"));

        assertThat(asMap(asMap(forwardCreate.get("properties")).get("currency")).get("const"))
            .isEqualTo(asMap(asMap(canonicalCreate.get("properties")).get("currency")).get("const"));
        assertThat(asMap(asMap(forwardCreate.get("properties")).get("branchId")).get("pattern"))
            .isEqualTo(asMap(asMap(canonicalCreate.get("properties")).get("branchId")).get("pattern"));
        assertThat(asMap(asMap(forwardCreate.get("properties")).get("branchId")).get("maxLength"))
            .isEqualTo(asMap(asMap(canonicalCreate.get("properties")).get("branchId")).get("maxLength"));

        assertThat(requiredOfAllOf(schema(forward, "Account")))
            .containsExactlyInAnyOrderElementsOf(requiredOfAllOf(schema(canonical, "Account")));
        assertThat(asMap(schema(forward, "AccountPage")).get("required"))
            .isEqualTo(asMap(schema(canonical, "AccountPage")).get("required"));

        for (String schemaName : List.of("CreateAccount", "Account", "AccountPage", "Problem")) {
            assertThat(resolvedBehavioralView(forward, schema(forward, schemaName)))
                .as("complete Account schema %s", schemaName)
                .isEqualTo(resolvedBehavioralView(canonical, schema(canonical, schemaName)));
        }
        assertThat(resolvedBehavioralView(canonical, component(canonical, "responses", "Problem")))
            .isEqualTo(resolvedBehavioralView(forward, component(forward, "responses", "Problem")));
    }

    @Test
    void forwardContractPublishesTransactionReadsAndNoWrites() throws Exception {
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);
        Map<String, Object> paths = asMap(forward.get("paths"));

        for (String path : TRANSACTION_COLLECTION_ROUTES) {
            Map<String, Object> pathItem = asMap(paths.get(path));
            assertThat(pathItem).as("transaction collection path %s", path).isNotNull();
            assertThat(pathItem.containsKey("get")).isTrue();
            assertThat(pathItem.containsKey("post")).isFalse();
        }
        Map<String, Object> detail = asMap(paths.get("/api/v1/transactions/{transactionId}"));
        assertThat(detail).isNotNull();
        assertThat(detail.containsKey("get")).isTrue();
        assertThat(detail.containsKey("put")).isFalse();
        assertThat(detail.containsKey("patch")).isFalse();
        assertThat(detail.containsKey("delete")).isFalse();

        // No write operation may target a transaction path anywhere in the contract.
        JsonNode operations = readFixture("transaction-read-operations.json");
        List<String> present = new ArrayList<>();
        for (JsonNode forbidden : operations.path("forbiddenWriteOperations")) {
            String[] parts = forbidden.asString().split(" ", 2);
            Map<String, Object> pathItem = asMap(paths.get(parts[1]));
            if (pathItem != null && pathItem.containsKey(parts[0].toLowerCase())) {
                present.add(forbidden.asString());
            }
        }
        assertThat(present).as("public transaction write operations are prohibited").isEmpty();
    }

    @Test
    void forwardContractTransactionSemanticsMatchApprovedDesign() throws Exception {
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);
        Map<String, Object> parameters = asMap(asMap(forward.get("components")).get("parameters"));
        Map<String, Object> schemas = asMap(asMap(forward.get("components")).get("schemas"));
        JsonNode approved = readFixture("transaction-read-operations.json");

        assertThat(asMap(asMap(parameters.get("TransactionPage")).get("schema")).get("default")).isEqualTo(0);
        assertThat(asMap(asMap(parameters.get("TransactionSize")).get("schema")).get("default")).isEqualTo(50);
        assertThat(asMap(asMap(parameters.get("TransactionSize")).get("schema")).get("maximum")).isEqualTo(100);
        assertThat(asMap(asMap(parameters.get("TransactionSort")).get("schema")).get("default"))
            .isEqualTo("occurredAt,desc");

        Map<String, Object> amount = asMap(asMap(asMap(schemas.get("TransactionResponse")).get("properties"))
            .get("amount"));
        assertThat(amount.get("type")).isEqualTo(approved.path("money").path("wireType").asText());
        assertThat(amount.get("exclusiveMinimum"))
            .isEqualTo(approved.path("money").path("exclusiveMinimum").asInt());
        assertThat(amount.get("multipleOf"))
            .isEqualTo(approved.path("money").path("multipleOf").asDouble());
        assertThat(amount.get("exclusiveMaximum"))
            .isEqualTo(approved.path("money").path("exclusiveMaximum").asLong());

        Map<String, Object> transactionSecurity = asMap(asList(operation(forward,
            "/api/v1/transactions/{transactionId}", "GET").get("security")).get(0));
        assertThat(asList(transactionSecurity.get("cognitoAccessToken")))
            .containsExactly(approved.path("access").path("oauthScope").asText());
        if (approved.path("collectionSemantics").path("dateBoundsInclusive").asBoolean()) {
            assertThat(String.valueOf(asMap(parameters.get("TransactionFromFilter")).get("description")))
                .containsIgnoringCase("inclusive");
            assertThat(String.valueOf(asMap(parameters.get("TransactionToFilter")).get("description")))
                .containsIgnoringCase("inclusive");
        }

        Map<String, Object> currency = asMap(asMap(asMap(schemas.get("TransactionResponse")).get("properties"))
            .get("currency"));
        assertThat(currency.containsKey("const")).as("currency must not be fixed to one code").isFalse();
        java.util.regex.Pattern iso = java.util.regex.Pattern.compile(String.valueOf(currency.get("pattern")));
        assertThat(iso.matcher("SGD").matches()).isTrue();
        assertThat(iso.matcher("HKD").matches()).isTrue();
        assertThat(iso.matcher("sgd").matches()).isFalse();

        assertThat(asMap(schemas.get("TransactionType")).get("enum")).isEqualTo(List.of("DEPOSIT", "WITHDRAWAL"));
        assertThat(asMap(schemas.get("TransactionStatus")).get("enum"))
            .isEqualTo(List.of("COMPLETED", "PENDING", "FAILED"));

        for (JsonNode route : approved.path("publicRoutes")) {
            Map<String, Object> transactionOperation = operation(
                forward, route.path("path").asText(), route.path("method").asText());
            assertThat(responseCodes(transactionOperation))
                .containsExactlyInAnyOrderElementsOf(jsonIntegerSet(route.path("responses")));
            for (Integer status : jsonIntegerSet(route.path("problemResponses"))) {
                Map<String, Object> response = asMap(asMap(transactionOperation.get("responses"))
                    .get(String.valueOf(status)));
                response = resolveResponseReference(forward, response);
                assertThat(asMap(response.get("content")))
                    .as("Problem media type for %s %s response %s",
                        route.path("method").asText(), route.path("path").asText(), status)
                    .containsKey("application/problem+json");
            }
        }
    }

    @Test
    void generatedArtifactAdvertisesAccountAndTransactionReadRoutes() throws Exception {
        // Phase 2 added the Account controllers and Phase 3 added the three read-only transaction
        // routes, so the generated artifact (produced from the running application) now advertises
        // both. No transaction write operation may appear.
        JsonNode generated = objectMapper.readTree(Files.readString(GENERATED_CONTRACT));
        assertThat(generated.path("paths").has("/api/v1/accounts"))
            .as("generated artifact must advertise the implemented Account routes")
            .isTrue();
        assertThat(generated.path("paths").has("/api/v1/accounts/{accountId}")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/accounts")).isTrue();
        assertThat(generated.path("components").path("schemas").has("CreateAccountRequest")).isTrue();
        assertThat(generated.path("components").path("schemas").has("AccountResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("AccountPageResponse")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/transactions")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/accounts/{accountId}/transactions")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/transactions/{transactionId}"))
            .as("generated artifact advertises the implemented Transaction read route")
            .isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionPageResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionPageMetadata")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/verify")).isFalse();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/verification-evidence")).isFalse();
        var reviewPath = generated.path("paths").path("/api/v1/clients/{clientId}/verification-reviews");
        assertThat(reviewPath.path("post").path("operationId").asText()).isEqualTo("submitVerificationReview");
        assertThat(reviewPath.path("get").path("operationId").asText()).isEqualTo("listVerificationReviews");
        assertThat(reviewPath.path("post").path("security").get(0).path("bearerAuth").get(0).asText())
            .isEqualTo("client-management/clients.write");
        assertThat(reviewPath.path("get").path("security").get(0).path("bearerAuth").get(0).asText())
            .isEqualTo("client-management/clients.read");
        assertThat(generated.path("components").path("schemas").path("SubmitVerificationReviewRequest")
            .path("properties").has("reviewedBy")).isFalse();
        assertThat(Files.exists(FORWARD_CONTRACT)).as("forward contract artifact exists").isTrue();

        // Byte-stable freeze of the deterministic artifact (paths and components are sorted).
        String frozenHash = readFixtureText("client-management-v1.sha256");
        String actualHash = java.util.HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(GENERATED_CONTRACT)));
        assertThat(actualHash)
            .as("the full generated Client API baseline, including paths, security, schemas and examples")
            .isEqualTo(frozenHash);
    }

    @Test
    void generatedArtifactTransactionReadOperationsMatchTheForwardContract() throws Exception {
        // Phase 3 evidence: the transaction read API implemented in Client Management must be
        // route-compatible with the frozen target contract on the wire-level properties that matter
        // to consumers: path, method, authority scope, and declared status codes.
        JsonNode generated = objectMapper.readTree(Files.readString(GENERATED_CONTRACT));
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);
        List<String> transactionRoutes = List.of(
            "/api/v1/clients/{clientId}/transactions",
            "/api/v1/accounts/{accountId}/transactions",
            "/api/v1/transactions/{transactionId}");

        for (String path : transactionRoutes) {
            JsonNode generatedPath = generated.path("paths").path(path);
            assertThat(generatedPath.isMissingNode())
                .as("generated artifact advertises Transaction path %s", path)
                .isFalse();
            Map<String, Object> forwardGet = asMap(asMap(asMap(forward.get("paths")).get(path)).get("get"));
            assertThat(forwardGet).as("forward get operation for %s", path).isNotNull();
            JsonNode generatedGet = generatedPath.path("get");
            assertThat(generatedGet.isMissingNode()).as("generated get for %s", path).isFalse();
            assertThat(generatedGet.path("security").get(0).path("bearerAuth").get(0).asText())
                .as("authority for GET %s", path)
                .isEqualTo(firstScope(forwardGet));
            Set<Integer> generatedCodes = new TreeSet<>();
            generatedGet.path("responses").properties().forEach(entry -> {
                try {
                    generatedCodes.add(Integer.parseInt(entry.getKey()));
                } catch (NumberFormatException ignored) {
                    // Non-numeric response keys are not part of the frozen surface.
                }
            });
            assertThat(generatedCodes)
                .as("status codes for GET %s", path)
                .containsExactlyInAnyOrderElementsOf(responseCodes(forwardGet));
            // No transaction write operation may be advertised.
            for (String method : List.of("post", "put", "patch", "delete")) {
                assertThat(generatedPath.has(method)).as("no %s write for %s", method, path).isFalse();
            }
        }
    }

    @Test
    void generatedArtifactAccountOperationsMatchTheForwardContract() throws Exception {
        // Phase 2 evidence: the Account API implemented in Client Management must be
        // route-compatible with the frozen target contract. Compare the generated artifact's
        // Account operations to the forward contract on the wire-level properties that matter to
        // consumers: path, method, authority scope, and declared status codes.
        JsonNode generated = objectMapper.readTree(Files.readString(GENERATED_CONTRACT));
        Map<String, Object> forward = loadYaml(FORWARD_CONTRACT);

        for (String path : ACCOUNT_ROUTES) {
            JsonNode generatedPath = generated.path("paths").path(path);
            assertThat(generatedPath.isMissingNode())
                .as("generated artifact advertises Account path %s", path)
                .isFalse();
            Map<String, Object> forwardPath = asMap(asMap(forward.get("paths")).get(path));
            assertThat(forwardPath).as("forward path %s", path).isNotNull();

            for (String method : List.of("get", "post", "delete")) {
                Map<String, Object> forwardOperation = asMap(forwardPath.get(method));
                if (forwardOperation == null) {
                    continue;
                }
                JsonNode generatedOperation = generatedPath.path(method);
                assertThat(generatedOperation.isMissingNode())
                    .as("generated artifact advertises %s %s", method, path)
                    .isFalse();
                assertThat(generatedOperation.path("security").get(0).path("bearerAuth").get(0).asText())
                    .as("authority for %s %s", method, path)
                    .isEqualTo(firstScope(forwardOperation));
                Set<Integer> generatedCodes = new TreeSet<>();
                generatedOperation.path("responses").properties().forEach(entry -> {
                    try {
                        generatedCodes.add(Integer.parseInt(entry.getKey()));
                    } catch (NumberFormatException ignored) {
                        // Non-numeric response keys are not part of the frozen surface.
                    }
                });
                assertThat(generatedCodes)
                    .as("status codes for %s %s", method, path)
                    .containsExactlyInAnyOrderElementsOf(responseCodes(forwardOperation));
            }
        }
    }

    @Test
    void canonicalTransactionExamplesSatisfyForwardContractRules() throws Exception {
        JsonNode examples = readFixture("transaction-read-examples.json");
        java.util.regex.Pattern currency = java.util.regex.Pattern.compile("^[A-Z]{3}$");

        for (JsonNode item : examples.path("list").path("items")) {
            assertThat(item.path("amount").isNumber()).isTrue();
            assertThat(item.path("amount").decimalValue()).isPositive();
            assertThat(item.path("amount").decimalValue().scale()).isLessThanOrEqualTo(4);
            assertThat(currency.matcher(item.path("currency").asString()).matches()).isTrue();
        }
        assertThat(examples.path("detail").path("amount").isNumber()).isTrue();
        assertThat(examples.path("detail").path("amount").decimalValue()).isPositive();
        assertThat(examples.path("detail").path("amount").decimalValue().scale()).isLessThanOrEqualTo(4);
        assertThat(currency.matcher(examples.path("detail").path("currency").asString()).matches()).isTrue();
    }

    // ---- helpers -----------------------------------------------------------------------------

    private JsonNode readFixture(String name) throws Exception {
        return objectMapper.readTree(Files.readString(FIXTURE_DIR.resolve(name)));
    }

    private String readFixtureText(String name) throws Exception {
        return Files.readString(FIXTURE_DIR.resolve(name)).trim();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadYaml(Path path) throws Exception {
        try (InputStream in = Files.newInputStream(path)) {
            return (Map<String, Object>) new Yaml().load(in);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value == null ? null : (Map<String, Object>) value;
    }

    private boolean isHttpMethod(String method) {
        return Set.of("get", "post", "put", "patch", "delete", "head", "options").contains(method.toLowerCase());
    }

    private Map<String, Object> operation(Map<String, Object> document, String path, String method) {
        Map<String, Object> pathItem = asMap(asMap(document.get("paths")).get(path));
        return pathItem == null ? null : asMap(pathItem.get(method.toLowerCase()));
    }

    private Map<String, Object> schema(Map<String, Object> document, String name) {
        return asMap(asMap(asMap(document.get("components")).get("schemas")).get(name));
    }

    private Map<String, Object> securityScheme(Map<String, Object> document, String name) {
        return component(document, "securitySchemes", name);
    }

    private Map<String, Object> authorizationCodeFlow(Map<String, Object> securityScheme) {
        return asMap(asMap(securityScheme.get("flows")).get("authorizationCode"));
    }

    private Map<String, Object> component(Map<String, Object> document, String section, String name) {
        return asMap(asMap(asMap(document.get("components")).get(section)).get(name));
    }

    /**
     * Removes documentation and code-generation labels while retaining every wire-level field.
     * The remaining view includes security, parameters, request bodies, media types, schemas,
     * response codes, response headers, formats, and validation constraints.
     */
    private Map<String, Object> resolvedBehavioralView(Map<String, Object> document, Map<String, Object> source) {
        return asMap(resolveLocalReferences(document, behavioralValue(source), new HashSet<>()));
    }

    private Object resolveLocalReferences(Map<String, Object> document, Object value, Set<String> resolving) {
        if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> map = asMap(rawMap);
            Object reference = map.get("$ref");
            if (reference != null) {
                String ref = String.valueOf(reference);
                if (!ref.startsWith("#/") || !resolving.add(ref)) {
                    return map;
                }
                Map<String, Object> resolved = new LinkedHashMap<>(asMap(resolvePointer(document, ref)));
                map.forEach((key, child) -> {
                    if (!"$ref".equals(key)) {
                        resolved.put(key, child);
                    }
                });
                Object result = resolveLocalReferences(document, behavioralValue(resolved), resolving);
                resolving.remove(ref);
                return result;
            }
            Map<String, Object> resolved = new LinkedHashMap<>();
            map.forEach((key, child) -> resolved.put(key,
                resolveLocalReferences(document, child, new HashSet<>(resolving))));
            return resolved;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream()
                .map(child -> resolveLocalReferences(document, child, new HashSet<>(resolving)))
                .toList();
        }
        return value;
    }

    private Object resolvePointer(Map<String, Object> document, String reference) {
        Object current = document;
        for (String segment : reference.substring(2).split("/")) {
            current = asMap(current).get(segment.replace("~1", "/").replace("~0", "~"));
        }
        return current;
    }

    private Map<String, Object> resolveResponseReference(Map<String, Object> document,
            Map<String, Object> response) {
        if (response.containsKey("$ref")) {
            return asMap(resolvePointer(document, String.valueOf(response.get("$ref"))));
        }
        return response;
    }

    private Set<Integer> jsonIntegerSet(JsonNode values) {
        Set<Integer> result = new TreeSet<>();
        values.forEach(value -> result.add(value.asInt()));
        return result;
    }

    private Object behavioralValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            map.forEach((key, child) -> {
                String name = String.valueOf(key);
                if (child != null && !Set.of("summary", "description", "tags", "operationId", "examples", "example")
                    .contains(name)) {
                    normalized.put(name, behavioralValue(child));
                }
            });
            return normalized;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(this::behavioralValue).toList();
        }
        return value;
    }

    private String firstScope(Map<String, Object> operation) {
        List<Object> security = asList(operation.get("security"));
        Map<String, Object> first = asMap(security.get(0));
        return String.valueOf(asList(first.values().iterator().next()).get(0));
    }

    @SuppressWarnings("unchecked")
    private List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    private List<String> requiredOfAllOf(Map<String, Object> schema) {
        List<String> required = new ArrayList<>();
        for (Object part : asList(schema.get("allOf"))) {
            Object declared = asMap(part).get("required");
            if (declared != null) {
                asList(declared).forEach(value -> required.add(String.valueOf(value)));
            }
        }
        return required;
    }

    private Set<Integer> responseCodes(Map<String, Object> operation) {
        Map<String, Object> responses = asMap(operation.get("responses"));
        Set<Integer> codes = new TreeSet<>();
        for (String key : responses.keySet()) {
            try {
                codes.add(Integer.parseInt(key));
            } catch (NumberFormatException ignored) {
                // Non-numeric keys such as "default" are not part of the frozen surface.
            }
        }
        return codes;
    }

    private Set<Integer> fixtureStatusCodes(JsonNode route) {
        Set<Integer> codes = new TreeSet<>();
        codes.add(route.path("success").asInt());
        for (JsonNode code : route.path("errors")) {
            codes.add(code.asInt());
        }
        return codes;
    }
}
