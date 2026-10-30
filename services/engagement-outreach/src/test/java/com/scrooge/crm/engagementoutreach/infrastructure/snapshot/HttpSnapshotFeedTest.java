package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static org.assertj.core.api.Assertions.*;
import com.scrooge.crm.engagementoutreach.domain.snapshot.*;
import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;

class HttpSnapshotFeedTest {
    private HttpServer server;
    private ExecutorService executor;
    private IntegrationClients clients;
    private HttpSnapshotFeed feed;
    private final JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
    private final List<String> keys = new CopyOnWriteArrayList<>(), tokens = new CopyOnWriteArrayList<>(), scopes = new CopyOnWriteArrayList<>(), queries = new CopyOnWriteArrayList<>();
    private final List<Long> sleeps = new ArrayList<>();
    private final Queue<Integer> statuses = new ConcurrentLinkedQueue<>();
    private String body, location, retryAfter;
    private long delay;
    private SnapshotFeed.Manifest manifest;
    private final AtomicInteger tokenRequests = new AtomicInteger(), sourceRequests = new AtomicInteger();

    @BeforeEach void start() throws Exception {
        manifest = new SnapshotFeed.Manifest(1, UUID.randomUUID(), "sg", Instant.now().minusSeconds(1), Instant.now().minusSeconds(1).plusSeconds(86400), 0);
        manifest = new SnapshotFeed.Manifest(1, manifest.snapshotId(), "sg", manifest.capturedAt(), manifest.capturedAt().plusSeconds(86400), 0);
        body = mapper.writeValueAsString(manifest);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor(); server.setExecutor(executor);
        server.createContext("/", exchange -> {
            String response;
            int status;
            if (exchange.getRequestURI().getPath().equals("/oauth2/token")) {
                scopes.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
                response = "{\"access_token\":\"synthetic-token-" + tokenRequests.incrementAndGet() + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}";
                status = 200;
            } else {
                sourceRequests.incrementAndGet();
                String key = exchange.getRequestHeaders().getFirst("Idempotency-Key"); if (key != null) keys.add(key);
                queries.add(exchange.getRequestURI().toString());
                tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
                Integer next = statuses.poll(); status = next == null ? 200 : next;
                response = body;
                try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (location != null) exchange.getResponseHeaders().set("Location", location);
            if (retryAfter != null) exchange.getResponseHeaders().set("Retry-After", retryAfter);
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            try { exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); }
            catch (java.io.IOException disconnected) { /* client timeout */ }
            finally { exchange.close(); }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        clients = new IntegrationClients(new IntegrationProperties(url, url, url + "/oauth2/token",
                "outreach-machine-test", "synthetic-test-secret", "sg", "key", Base64.getEncoder().encodeToString(new byte[32]),
                "user-management/authorization.check", "user-management/audit-events.write", "client-management/internal.access"));
        feed = new HttpSnapshotFeed(clients, mapper, sleeps::add);
    }
    @AfterEach void stop() { clients.closeFactsExecutor(); server.stop(0); executor.shutdownNow(); }

    @Test void actualClientCredentialsUseOnlyFactsScopeAndSameKeyAcrossRetry() {
        UUID key = UUID.randomUUID(); statuses.addAll(List.of(503, 429, 200)); retryAfter = "99999999";
        assertThat(feed.capture(key)).isEqualTo(manifest);
        assertThat(keys).containsExactly(key.toString(), key.toString(), key.toString());
        assertThat(scopes).hasSize(1); assertThat(scopes.getFirst()).contains("outreach-facts.read").doesNotContain("authorization.check", "internal.access", "audit-events");
        assertThat(tokens).contains("Bearer synthetic-token-1");
        assertThat(tokens.getFirst()).startsWith("Basic ");
        assertThat(sleeps).hasSize(2).allMatch(ms -> ms >= 5000 && ms <= 5100);
    }
    @Test void a401RefreshesOnlyTheFactsRegistrationOnce() {
        statuses.addAll(List.of(401, 200)); feed.capture(UUID.randomUUID());
        assertThat(tokenRequests.get()).isEqualTo(2);
        assertThat(tokens).contains("Bearer synthetic-token-1", "Bearer synthetic-token-2");
        statuses.addAll(List.of(401, 401));
        assertThatThrownBy(() -> feed.capture(UUID.randomUUID())).isInstanceOfSatisfying(SnapshotFault.class,
                fault -> assertThat(fault.kind()).isEqualTo(SnapshotFault.Kind.AUTHORIZATION));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {403, 404, 410, 302})
    void denialExpiryAndRedirectsNeverFallbackOrRetry(int status) {
        statuses.add(status); location = "http://127.0.0.1:1/should-never-be-requested";
        assertThatThrownBy(() -> feed.capture(UUID.randomUUID())).isInstanceOf(SnapshotFault.class);
        assertThat(sourceRequests.get()).isEqualTo(1); assertThat(sleeps).isEmpty();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"{}", "null", "{\"schemaVersion\":\"1\"}", "<html>bad</html>"})
    void malformedOrMissingFieldsAreNotCoerced(String value) {
        body = value;
        assertThatThrownBy(() -> feed.capture(UUID.randomUUID())).isInstanceOfSatisfying(SnapshotFault.class,
                fault -> assertThat(fault.kind()).isEqualTo(SnapshotFault.Kind.INVALID));
        assertThat(sourceRequests.get()).isEqualTo(1);
    }
    @Test void pagingUsesFixedPathAndSafelyEncodesOpaqueCursor() {
        body = mapper.writeValueAsString(new SnapshotFeed.Page(1, manifest.snapshotId(), "sg", manifest.capturedAt(), manifest.expiresAt(), 0, List.of(), null));
        var page = feed.page(manifest, "https://other.invalid/?a=1&b=2", 100);
        page.validate(manifest, 100);
        assertThat(queries.getFirst()).startsWith("/internal/v1/outreach-client-snapshots/" + manifest.snapshotId() + "/clients?")
                .contains("cursor=https%3A%2F%2Fother.invalid%2F%3Fa%3D1%26b%3D2");
    }
    @Test void readTimeoutIsBoundedAndNeverChangesCreationKey() {
        delay = 2300;
        UUID key = UUID.randomUUID();
        assertThatThrownBy(() -> feed.capture(key)).isInstanceOfSatisfying(SnapshotFault.class,
                fault -> assertThat(fault.kind()).isEqualTo(SnapshotFault.Kind.UNAVAILABLE));
        assertThat(keys).hasSize(3).containsOnly(key.toString());
    }
    @Test void sourceContractContainsExactlyTheFieldsOurStrictDecoderExpects() throws Exception {
        var contract = mapper.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("../client-management/openapi/client-management-v1.json")));
        assertThat(contract.path("components").path("schemas").path("OutreachSnapshotManifest").path("required").size()).isEqualTo(6);
        assertThat(contract.path("components").path("schemas").path("OutreachClientFacts").path("required").size()).isEqualTo(11);
        assertThat(contract.path("paths").has("/internal/v1/outreach-client-snapshots/{snapshotId}/clients")).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"PENDING_SUBMISSION", "PROCESSING", "MANUAL_REVIEW_REQUIRED"})
    void documentVerificationStatesRemainUnverifiedWithoutRejectingTheWholeFeed(String status) {
        var m = new SnapshotFeed.Manifest(1, manifest.snapshotId(), "sg", manifest.capturedAt(), manifest.expiresAt(), 1);
        var facts = new SnapshotFeed.Facts(UUID.randomUUID(), "sg", "synthetic-agent", "Synthetic",
                LocalDate.of(1980, 1, 1), LocalDate.of(2020, 1, 1), "INACTIVE", "UNVERIFIED", List.of(), 0, "0.0000");
        body = mapper.writeValueAsString(new SnapshotFeed.Page(1, m.snapshotId(), "sg", m.capturedAt(), m.expiresAt(), 1, List.of(facts), null))
                .replace("\"UNVERIFIED\"", "\"" + status + "\"");
        var page = feed.page(m, null, 100);
        page.validate(m, 100);
        assertThat(page.items().getFirst().verificationStatus()).isEqualTo("UNVERIFIED");
        assertThat(page.items().getFirst().clientLifecycle()).isEqualTo("INACTIVE");
    }
}
