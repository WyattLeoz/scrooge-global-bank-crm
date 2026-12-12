package com.scrooge.crm.meetingcopilot.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.scrooge.crm.meetingcopilot.support.OpenApiSchemaChecker;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Holds the local CRM/identity stand-in ({@code dev/server.mjs}) to the contracts the real services
 * publish, so the copilot is developed against shapes the real services will honour.
 *
 * <p><b>Boundary named explicitly:</b> this proves the stand-in's response SHAPES and status codes
 * against the teammates' own OpenAPI files (client-management, account-management, user-management)
 * and, for the transaction service - which has no OpenAPI file in the repo - against a schema written
 * out from its source (commit 0974e5c). It says nothing about the real services' behaviour. It reads
 * the sibling services' files read-only and is skipped, loudly, when they or {@code node} are absent
 * (for example inside the service's Docker build context).
 */
class StandInContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private static final Path MODULE = Path.of("").toAbsolutePath();
    private static final Path DEV_SERVER = MODULE.resolve("dev/server.mjs");
    private static final Path CLIENT_SPEC = MODULE.resolve("../client-management/openapi/client-management-v1.json").normalize();
    private static final Path ACCOUNT_SPEC = MODULE.resolve("../account-mgmt/openapi/account-management.yaml").normalize();
    private static final Path USER_SPEC = MODULE.resolve("../user-management/openapi/user-management-v1.yaml").normalize();

    private static final String MACHINE_ID = "contract-machine";
    private static final String MACHINE_SECRET = "contract-secret";
    private static final String AMELIA = "20000000-0000-4000-8000-000000000001";
    private static final String MARCUS = "20000000-0000-4000-8000-000000000004";

    private static Process standIn;
    private static Path standInLog;
    private static int identityPort;
    private static int userPort;
    private static int clientPort;
    private static int accountPort;
    private static int transactionPort;
    private static int zoomPort;
    private static OpenApiSchemaChecker clientContract;
    private static OpenApiSchemaChecker accountContract;
    private static OpenApiSchemaChecker userContract;

    private record Reply(int status, String contentType, JsonNode body) {
    }

    @BeforeAll
    static void startStandInAndLoadContracts() throws Exception {
        assumeTrue(Files.exists(DEV_SERVER), "dev/server.mjs not present");
        assumeTrue(Files.exists(CLIENT_SPEC) && Files.exists(ACCOUNT_SPEC) && Files.exists(USER_SPEC),
                "sibling services' OpenAPI files not present: contract check skipped, NOT passed");
        assumeTrue(nodeIsAvailable(), "node is not on the PATH: contract check skipped, NOT passed");

        clientContract = new OpenApiSchemaChecker(JSON.readTree(Files.readString(CLIENT_SPEC)));
        accountContract = new OpenApiSchemaChecker(yaml(ACCOUNT_SPEC));
        userContract = new OpenApiSchemaChecker(yaml(USER_SPEC));

        identityPort = freePort();
        userPort = freePort();
        clientPort = freePort();
        accountPort = freePort();
        transactionPort = freePort();
        zoomPort = freePort(); // not the default 9098: a stand-in left running for a developer must not collide with this one
        standInLog = Files.createTempFile("stand-in-contract", ".log");
        ProcessBuilder builder = new ProcessBuilder("node", DEV_SERVER.toString())
                .redirectErrorStream(true)
                .redirectOutput(standInLog.toFile());
        Map<String, String> env = builder.environment();
        env.put("STAND_IN_IDENTITY_PORT", String.valueOf(identityPort));
        env.put("STAND_IN_USER_PORT", String.valueOf(userPort));
        env.put("STAND_IN_CLIENT_PORT", String.valueOf(clientPort));
        env.put("STAND_IN_ACCOUNT_PORT", String.valueOf(accountPort));
        env.put("STAND_IN_TRANSACTION_PORT", String.valueOf(transactionPort));
        env.put("STAND_IN_ZOOM_PORT", String.valueOf(zoomPort));
        env.put("STAND_IN_ISSUER", "http://127.0.0.1:" + identityPort);
        env.put("CRM_COPILOT_MACHINE_CLIENT_ID", MACHINE_ID);
        env.put("CRM_COPILOT_MACHINE_CLIENT_SECRET", MACHINE_SECRET);
        env.put("CRM_COPILOT_MACHINE_SCOPE", "transaction-management/read");
        standIn = builder.start();

        for (int attempt = 0; attempt < 60; attempt++) {
            try {
                if (get(identity("/dev/status"), null).status() == 200) {
                    return;
                }
            } catch (IOException | RuntimeException notYet) {
                Thread.sleep(250);
            }
        }
        throw new IllegalStateException("stand-in did not start; log: " + Files.readString(standInLog));
    }

    @AfterAll
    static void stopStandIn() {
        if (standIn != null) {
            standIn.destroyForcibly();
        }
    }

    // --- identity ---------------------------------------------------------------------------

    @Test
    void issuedAccessTokensCarryTheClaimsACognitoAccessTokenCarries() throws Exception {
        String token = tokenFor("maya");
        JsonNode header = JSON.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[0]));
        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        JsonNode jwks = get(identity("/.well-known/jwks.json"), null).body();

        assertThat(header.get("alg").asText()).isEqualTo("RS256");
        assertThat(jwks.get("keys").get(0).get("kid").asText()).isEqualTo(header.get("kid").asText());
        assertThat(claims.get("iss").asText()).isEqualTo("http://127.0.0.1:" + identityPort);
        assertThat(claims.get("token_use").asText()).isEqualTo("access");
        assertThat(claims.get("client_id").asText()).isEqualTo("scrooge-web-dev");
        assertThat(claims.get("sub").asText()).matches("[0-9a-f-]{36}");
        assertThat(claims.get("scope").asText()).contains("client-management/clients.read", "accounts.read");
        assertThat(claims.has("origin_jti")).isTrue();
        assertThat(claims.has("auth_time")).isTrue();
        assertThat(claims.has("custom:legal_entity_id")).isTrue();
    }

    @Test
    void machineTokensCarryNoUserSessionClaimsLikeCognitoClientCredentialsTokens() throws Exception {
        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(machineToken().split("\\.")[1]));

        assertThat(claims.get("sub").asText()).isEqualTo(MACHINE_ID);
        assertThat(claims.get("client_id").asText()).isEqualTo(MACHINE_ID);
        assertThat(claims.has("origin_jti")).isFalse();
        assertThat(claims.has("auth_time")).isFalse();
    }

    // --- client-management ------------------------------------------------------------------

    @Test
    void clientListMatchesTheRealClientManagementContract() throws Exception {
        Reply reply = get(client("/api/v1/clients"), tokenFor("maya"));

        assertThat(reply.status()).isEqualTo(200);
        assertConforms(clientContract, clientContract.responseSchema("/api/v1/clients", "get", 200, "application/json"), reply.body());
        assertThat(reply.body().get("items")).hasSize(3);
    }

    @Test
    void clientDetailMatchesTheRealClientManagementContract() throws Exception {
        Reply reply = get(client("/api/v1/clients/" + AMELIA), tokenFor("maya"));

        assertThat(reply.status()).isEqualTo(200);
        assertConforms(clientContract, clientContract.responseSchema("/api/v1/clients/{clientId}", "get", 200, "application/json"), reply.body());
    }

    @Test
    void clientActivityMatchesTheRealClientManagementContract() throws Exception {
        Reply reply = get(client("/api/v1/clients/" + AMELIA + "/activity"), tokenFor("maya"));

        assertThat(reply.status()).isEqualTo(200);
        assertConforms(clientContract, clientContract.responseSchema("/api/v1/clients/{clientId}/activity", "get", 200, "application/json"), reply.body());
        assertThat(reply.body().get("items").size()).isGreaterThan(0);
    }

    @Test
    void deniedClientReadsUseTheDocumentedStatusesAndProblemJson() throws Exception {
        String template = "/api/v1/clients/{clientId}";
        List<Object[]> cases = List.of(
                new Object[] {"no token", null, AMELIA, 401, "authentication-required"},
                new Object[] {"admin", tokenFor("nadia"), AMELIA, 403, "operation-forbidden"},
                new Object[] {"disabled agent", tokenFor("dora"), AMELIA, 403, "operation-forbidden"},
                new Object[] {"missing scope", tokenWithScopes("maya", List.of("aws.cognito.signin.user.admin")), AMELIA, 403, "insufficient-scope"},
                new Object[] {"another agent's client", tokenFor("maya"), MARCUS, 404, "client-not-found"});

        for (Object[] c : cases) {
            Reply reply = get(client("/api/v1/clients/" + c[2]), (String) c[1]);
            String label = c[0] + " -> " + c[3];
            assertThat(reply.status()).as(label).isEqualTo(c[3]);
            assertThat(clientContract.documents(template, "get", (int) c[3])).as(label + " is documented by the real contract").isTrue();
            assertThat(reply.contentType()).as(label).startsWith("application/problem+json");
            assertThat(reply.body().get("code").asText()).as(label).isEqualTo(c[4]);
            assertConforms(clientContract, clientContract.responseSchema(template, "get", (int) c[3], "application/problem+json"), reply.body());
        }
    }

    // --- account-management -----------------------------------------------------------------

    @Test
    void accountListMatchesTheRealAccountManagementContract() throws Exception {
        String template = "/api/v1/clients/{clientId}/accounts";
        Reply reply = get(account("/api/v1/clients/" + AMELIA + "/accounts"), tokenFor("maya"));

        assertThat(reply.status()).isEqualTo(200);
        assertConforms(accountContract, accountContract.responseSchema(template, "get", 200, "application/json"), reply.body());
        assertThat(reply.body().get("items")).hasSize(2);

        Reply foreign = get(account("/api/v1/clients/" + AMELIA + "/accounts"), tokenFor("ben"));
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(accountContract.documents(template, "get", 404)).isTrue();
    }

    // --- user-management --------------------------------------------------------------------

    @Test
    void currentUserMatchesTheRealUserManagementContract() throws Exception {
        Reply reply = get(user("/api/v1/me"), tokenFor("maya"));

        assertThat(reply.status()).isEqualTo(200);
        assertConforms(userContract, userContract.responseSchema("/api/v1/me", "get", 200, "application/json"), reply.body());
        assertThat(get(user("/api/v1/me"), null).status()).isEqualTo(401);
        assertThat(userContract.documents("/api/v1/me", "get", 401)).isTrue();
    }

    // --- transaction service (no OpenAPI file in the repo: schema written from its source) ---

    @Test
    void transactionsMatchTheTransactionServiceDtosAndRejectUserTokens() throws Exception {
        // TransactionPageResponse / TransactionResponse / TransactionType / TransactionStatus at commit 0974e5c.
        JsonNode schema = JSON.readTree("""
                {"type":"object","required":["items","page","size","totalItems","totalPages"],"properties":{
                  "items":{"type":"array","items":{"type":"object",
                    "required":["transactionId","clientId","transactionType","amount","transactionDate","status"],
                    "properties":{"transactionId":{"type":"string","format":"uuid"},"clientId":{"type":"string","format":"uuid"},
                      "transactionType":{"type":"string","enum":["DEPOSIT","WITHDRAWAL"]},"amount":{"type":"number"},
                      "transactionDate":{"type":"string","format":"date-time"},
                      "status":{"type":"string","enum":["COMPLETED","PENDING","FAILED"]}}}},
                  "page":{"type":"integer"},"size":{"type":"integer"},"totalItems":{"type":"integer"},"totalPages":{"type":"integer"}}}
                """);
        String path = "/internal/v1/clients/" + AMELIA + "/transactions?page=0&size=50&sort=transactionDate,desc";

        Reply reply = get(transaction(path), machineToken());
        assertThat(reply.status()).isEqualTo(200);
        assertThat(new OpenApiSchemaChecker(JSON.readTree("{}")).check(schema, reply.body())).isEmpty();
        assertThat(reply.body().get("items")).hasSize(2);

        assertThat(get(transaction(path), tokenFor("maya")).status()).as("a user token is not a machine token").isEqualTo(401);
        assertThat(get(transaction(path), null).status()).isEqualTo(401);
    }

    // --- helpers ----------------------------------------------------------------------------

    private static void assertConforms(OpenApiSchemaChecker contract, JsonNode schema, JsonNode body) {
        assertThat(contract.check(schema, body)).as("differences from the real contract").isEmpty();
    }

    private static String tokenFor(String persona) throws Exception {
        return tokenWithScopes(persona, null);
    }

    private static String tokenWithScopes(String persona, List<String> scopes) throws Exception {
        String body = scopes == null
                ? "{\"persona\":\"" + persona + "\"}"
                : "{\"persona\":\"" + persona + "\",\"scopes\":" + JSON.writeValueAsString(scopes) + "}";
        return send(HttpRequest.newBuilder(URI.create(identity("/dev/tokens"))).POST(HttpRequest.BodyPublishers.ofString(body))).body().get("accessToken").asText();
    }

    private static String machineToken() throws Exception {
        String basic = Base64.getEncoder().encodeToString((MACHINE_ID + ":" + MACHINE_SECRET).getBytes());
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(identity("/oauth2/token")))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&scope=transaction-management%2Fread"));
        return send(request).body().get("access_token").asText();
    }

    private static Reply get(String url, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return send(request);
    }

    private static Reply send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = HTTP.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        String text = response.body();
        return new Reply(response.statusCode(), response.headers().firstValue("content-type").orElse(""),
                text == null || text.isBlank() ? JSON.createObjectNode() : JSON.readTree(text));
    }

    private static String identity(String path) {
        return "http://127.0.0.1:" + identityPort + path;
    }

    private static String client(String path) {
        return "http://127.0.0.1:" + clientPort + path;
    }

    private static String account(String path) {
        return "http://127.0.0.1:" + accountPort + path;
    }

    private static String user(String path) {
        return "http://127.0.0.1:" + userPort + path;
    }

    private static String transaction(String path) {
        return "http://127.0.0.1:" + transactionPort + path;
    }

    private static JsonNode yaml(Path file) throws IOException {
        return JSON.valueToTree(new Yaml().load(Files.readString(file)));
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static boolean nodeIsAvailable() {
        try {
            Process probe = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
            probe.getInputStream().readAllBytes();
            return probe.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
