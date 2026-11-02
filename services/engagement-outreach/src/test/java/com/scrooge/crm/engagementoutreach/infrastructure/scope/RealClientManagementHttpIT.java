package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.engagementoutreach.support.ClientManagementFixtureBuild;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client Management's access decision over real HTTP: a separate Client Management process (its
 * test fixture application, built through its own POM) with its own database, and signed machine
 * tokens. Outreach asks it RECORD_OUTREACH before recording and READ_OUTREACH_HISTORY before
 * reading, and copies nothing from it.
 */
@Testcontainers
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class RealClientManagementHttpIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer OUTREACH = new PostgreSQLContainer(Postgres17.IMAGE);
    @Container
    static final PostgreSQLContainer SOURCE = new PostgreSQLContainer(Postgres17.IMAGE);

    static final String ENTITY = "http-fixture-entity";
    static final String MACHINE = "real-http-outreach";
    static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    static final RSAKey KEY = key();
    static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    /** Stands in for Cognito (JWKS, machine tokens) and User Management (authorization checks). */
    static final HttpServer IDENTITY = identity();
    static final int SOURCE_PORT = freePort();
    static final String SOURCE_URL = "http://127.0.0.1:" + SOURCE_PORT;
    static final String ISSUER = "http://127.0.0.1:" + IDENTITY.getAddress().getPort();
    static final List<String> TOKEN_SCOPES = new CopyOnWriteArrayList<>();
    static Process source;
    static Path logs;

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvcTester mvc;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("crm.outreach.integration.user-management-base-url", () -> ISSUER);
        registry.add("crm.outreach.integration.client-management-base-url", () -> SOURCE_URL);
        registry.add("crm.outreach.integration.token-uri", () -> ISSUER + "/oauth2/token");
        registry.add("crm.outreach.integration.client-id", () -> MACHINE);
        registry.add("crm.outreach.integration.client-secret", () -> "synthetic-http-secret");
        registry.add("crm.outreach.integration.legal-entity-id", () -> ENTITY);
        registry.add("crm.outreach.integration.audit-key-id", () -> "synthetic-key");
        registry.add("crm.outreach.integration.audit-key", () -> IntegrationFixtures.AUDIT_KEY);
    }

    @BeforeAll
    static void startRealClientManagement() throws Exception {
        Postgres17.requireVersion(OUTREACH, "real-http-outreach");
        Postgres17.requireVersion(SOURCE, "real-http-client-management");
        logs = Files.createTempDirectory("outreach-real-source-");
        Path root = Path.of("../..").toAbsolutePath().normalize();
        Path classpathFile = logs.resolve("classpath.txt");
        Process build = ClientManagementFixtureBuild.start(root, classpathFile, logs.resolve("build.log"));
        assertThat(build.waitFor(120, TimeUnit.SECONDS)).as("Client Management fixture build, see %s", logs).isTrue();
        assertThat(build.exitValue()).as("Client Management fixture build, see %s%n%s", logs,
                Files.readString(logs.resolve("build.log"))).isZero();
        String classpath = root.resolve("services/client-management/target/test-classes") + File.pathSeparator
                + root.resolve("services/client-management/target/classes") + File.pathSeparator
                + Files.readString(classpathFile).strip();
        List<String> args = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-Xmx384m", "-cp", classpath,
                "com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachHttpFixtureApplication",
                "--spring.profiles.active=test", "--server.port=" + SOURCE_PORT,
                "--spring.datasource.url=" + SOURCE.getJdbcUrl(),
                "--spring.datasource.username=" + SOURCE.getUsername(),
                "--spring.datasource.password=" + SOURCE.getPassword(),
                "--fixture.public-key=" + Base64.getEncoder().encodeToString(KEY.toRSAPublicKey().getEncoded()),
                "--crm.cognito.allowed-client-ids=fixture-human",
                "--crm.cognito.outreach-client-id=" + MACHINE,
                "--crm.user-management.base-url=" + ISSUER,
                "--spring.security.oauth2.client.provider.user-management-cognito.token-uri=" + ISSUER + "/oauth2/token"));
        for (String setting : List.of("crm.user-management", "crm.core-banking", "crm.account-migration",
                "crm.client.account-audit.dispatcher", "crm.client.transaction-read-audit.dispatcher",
                "crm.client.import-audit.dispatcher")) {
            args.add("--" + setting + ".legal-entity-id=" + ENTITY);
        }
        source = new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true)
                .redirectOutput(logs.resolve("source.log").toFile()).start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline && source.isAlive()) {
            try {
                HttpRequest ready = HttpRequest.newBuilder(URI.create(SOURCE_URL + "/actuator/health/readiness"))
                        .timeout(Duration.ofSeconds(2)).GET().build();
                if (HTTP.send(ready, HttpResponse.BodyHandlers.ofString()).statusCode() == 200) {
                    return;
                }
            } catch (Exception starting) {
                // Not listening yet.
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Real Client Management did not become ready; logs=" + logs);
    }

    @AfterAll
    static void close() throws Exception {
        if (source != null) {
            source.destroy();
            if (!source.waitFor(10, TimeUnit.SECONDS)) {
                source.destroyForcibly();
            }
        }
        IDENTITY.stop(0);
        EXECUTOR.shutdownNow();
    }

    @Test
    void clientManagementDecidesRecordingAndReadingForTheOwningAgentOnly() throws Exception {
        UUID client = createClientOwnedByMaya();

        assertThat(log(MAYA, client)).hasStatus(201);
        MvcTestResult history = history(MAYA, client);
        assertThat(history).hasStatusOk();
        assertThat(history).bodyJson().extractingPath("$.items[0].channel").isEqualTo("BRANCH");

        // Another agent: both decisions are refusals, which look like an unknown client.
        assertThat(log(BEN, client)).hasStatus(404);
        assertThat(history(BEN, client)).hasStatus(404);
        // A client Client Management does not know.
        UUID unknown = UUID.randomUUID();
        assertThat(log(MAYA, unknown)).hasStatus(404);
        assertThat(history(MAYA, unknown)).hasStatus(404);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ?", Integer.class, client))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT legal_entity_id FROM contact_attempt WHERE client_id = ?", String.class,
                client)).isEqualTo(ENTITY);
        assertThat(TOKEN_SCOPES).contains("client-management/internal.access")
                .doesNotContain("client-management/outreach-facts.read");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_profile_snapshot", Integer.class)).isZero();
    }

    // --- Outreach ----------------------------------------------------------------------------------

    private MvcTestResult log(String agent, UUID client) {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", client).header("Authorization", bearer(agent))
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"direction\":\"INBOUND\",\"channel\":\"BRANCH\",\"purpose\":\"SERVICE\",\"outcome\":\"CONNECTED\"}")
                .exchange();
    }

    private MvcTestResult history(String agent, UUID client) {
        return mvc.get().uri("/api/v1/outreach/clients/{id}/attempts", client).header("Authorization", bearer(agent))
                .exchange();
    }

    // --- Client Management ---------------------------------------------------------------------------

    /** A synthetic client created through Client Management's own API by Maya, who then owns it. */
    private static UUID createClientOwnedByMaya() throws Exception {
        JsonNode created = source("POST", "/api/v1/clients", """
                {"firstName":"Fixture","lastName":"Synthetic","dateOfBirth":"1980-01-01","gender":"Female",
                 "email":"outreach-fixture@example.test","phoneNumber":"+6581000001","address":"Synthetic test address",
                 "city":"Singapore","state":"Singapore","country":"Singapore","postalCode":"018983"}""", 201);
        UUID id = UUID.fromString(created.path("clientId").asString());
        source("POST", "/api/v1/clients/" + id + "/verification-reviews", """
                {"profileVersion":0,"reviewMethod":"IN_PERSON","evidenceReference":"OUTREACH-SYNTHETIC-MANUAL-REVIEW",
                 "result":"PASSED","reasonCode":"MANUAL_REVIEW_PASSED","identityEvidenceReviewed":true,
                 "nameMatches":true,"dateOfBirthMatches":true,"attested":true}""", 201);
        return id;
    }

    private static JsonNode source(String method, String path, String json, int expected) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(SOURCE_URL + path)).timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token("fixture-human", MAYA,
                        "client-management/clients.read client-management/clients.write"))
                .header("X-CRM-User-Initiated", "true").header("Idempotency-Key", UUID.randomUUID().toString())
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json)).build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(expected);
        return response.body().isBlank() ? JSON.nullNode() : JSON.readTree(response.body());
    }

    // --- identity ------------------------------------------------------------------------------------

    static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("outreach-http-throwaway").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 0, java.net.InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static HttpServer identity() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(EXECUTOR);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String response;
                int status = 200;
                if (path.equals("/jwks")) {
                    response = new JWKSet(KEY.toPublicJWK()).toString();
                } else if (path.equals("/oauth2/token")) {
                    String scope = Arrays.stream(request.split("&")).filter(v -> v.startsWith("scope="))
                            .map(v -> URLDecoder.decode(v.substring(6), StandardCharsets.UTF_8)).findFirst().orElse("");
                    TOKEN_SCOPES.add(scope);
                    String basic = exchange.getRequestHeaders().getFirst("Authorization");
                    String caller = new String(Base64.getDecoder().decode(basic.substring(6)), StandardCharsets.UTF_8)
                            .split(":", 2)[0];
                    response = JSON.writeValueAsString(Map.of("access_token", token(caller, null, scope),
                            "token_type", "Bearer", "expires_in", 3600));
                } else if (path.equals("/internal/v1/authorization-checks")) {
                    String subject = JSON.readTree(request).path("subject").asString();
                    response = JSON.writeValueAsString(Map.of("granted", true, "userId", subject,
                            "role", subject.equals(NADIA) ? "ADMIN" : "AGENT", "accountStatus", "ACTIVE",
                            "checkedAt", Instant.now().toString()));
                } else {
                    response = "{}";
                    status = 404;
                }
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String token(String client, String subject, String scope) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                    .issuer("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL")
                    .claim("client_id", client).claim("token_use", "access").claim("scope", scope)
                    .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600)))
                    .jwtID(UUID.randomUUID().toString());
            if (subject != null) {
                builder.subject(subject).claim("origin_jti", UUID.randomUUID().toString())
                        .claim("auth_time", now.getEpochSecond());
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                    builder.build());
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
