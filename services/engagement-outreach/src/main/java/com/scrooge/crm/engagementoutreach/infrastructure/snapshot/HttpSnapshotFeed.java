package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;
import static com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.require;

import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFault;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.DependencyFailure;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResilientCall;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Dedicated token scope, bounded retries/body, fixed paths and no redirect following. */
public final class HttpSnapshotFeed implements SnapshotFeed {
    static final String BASE = "/internal/v1/outreach-client-snapshots";
    private static final int MAX_BODY = 16 * 1024 * 1024;
    private static final Set<String> MANIFEST = Set.of("schemaVersion", "snapshotId", "legalEntityId", "capturedAt", "expiresAt", "totalClients");
    private static final Set<String> PAGE = Set.of("schemaVersion", "snapshotId", "legalEntityId", "capturedAt", "expiresAt", "totalClients", "items", "nextCursor");
    private static final Set<String> FACTS = Set.of("clientId", "legalEntityId", "owningAgentId", "displayName", "dateOfBirth", "relationshipStart", "clientLifecycle", "verificationStatus", "accountTypes", "activeAccountCount", "totalInitialDeposit");
    private final ResilientCall guard = new ResilientCall(new ResiliencePolicy("client-facts",
            java.time.Duration.ofMillis(500), java.time.Duration.ofSeconds(2), 10, 50,
            java.time.Duration.ofSeconds(30), 1, 1));
    private final RestClient client;
    private final IntegrationClients clients;
    private final ObjectMapper mapper;
    private final java.util.function.LongConsumer sleep;

    public HttpSnapshotFeed(IntegrationClients clients, ObjectMapper mapper) {
        this(clients, mapper, millis -> {
            try { Thread.sleep(millis); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new SnapshotFault(SnapshotFault.Kind.UNAVAILABLE); }
        });
    }
    public HttpSnapshotFeed(IntegrationClients clients, ObjectMapper mapper, java.util.function.LongConsumer sleep) {
        this.clients = clients; this.client = clients.clientFacts(); this.mapper = mapper; this.sleep = sleep;
    }
    @Override public Manifest capture(UUID key) {
        JsonNode node = request(() -> client.post().uri(BASE).header("Idempotency-Key", key.toString()).body(java.util.Map.of()), true);
        shape(node, MANIFEST); envelope(node);
        return convert(node, Manifest.class);
    }
    @Override public Page page(Manifest manifest, String cursor, int size) {
        JsonNode node = request(() -> client.get().uri(builder -> {
            builder.path(BASE + "/" + manifest.snapshotId() + "/clients").queryParam("size", size);
            if (cursor != null) builder.queryParam("cursor", "{cursor}");
            return cursor == null ? builder.build() : builder.build(cursor);
        }), false);
        shape(node, PAGE); envelope(node);
        require(node.path("items").isArray());
        require(node.path("nextCursor").isNull() || node.path("nextCursor").isString());
        for (JsonNode fact : node.path("items")) {
            shape(fact, FACTS);
            for (String field : FACTS) {
                JsonNode value = fact.path(field);
                if (field.equals("activeAccountCount")) require(value.isIntegralNumber() && value.canConvertToInt());
                else if (field.equals("accountTypes")) {
                    require(value.isArray()); for (JsonNode type : value) require(type.isString());
                } else require(value.isString());
            }
        }
        return convert(node, Page.class);
    }
    private JsonNode request(Supplier<RestClient.RequestHeadersSpec<?>> build, boolean capture) {
        boolean refreshed = false;
        for (int attempt = 0; attempt < 3; attempt++) {
            Reply reply;
            try {
                reply = guard.call(() -> {
                  try {
                    Reply answer = build.get().attributes(clientRegistrationId(IntegrationClients.CLIENT_FACTS))
                        .attributes(principal(IntegrationClients.MACHINE_PRINCIPAL)).exchange((request, response) -> {
                            int status = response.getStatusCode().value();
                            if (status == 200 || status == 201) {
                                require(status == 200 || capture);
                                byte[] body = response.getBody().readNBytes(MAX_BODY + 1);
                                require(body.length <= MAX_BODY);
                                String contentType = response.getHeaders().getFirst("Content-Type");
                                require(contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("application/json"));
                                return new Reply(status, body, 0);
                            }
                            long delay = 0;
                            String retry = response.getHeaders().getFirst("Retry-After");
                            if (retry != null) delay = retryDelay(retry);
                            return new Reply(status, null, delay);
                        });
                    if (answer.status == 429 || answer.status >= 500) throw new Retryable(answer);
                    return answer;
                  } catch (RestClientException | OAuth2AuthorizationException e) {
                    throw new DependencyFailure("Snapshot transport unavailable");
                  }
                });
            } catch (SnapshotFault e) { throw e;
            } catch (Retryable retry) { reply = retry.reply;
            } catch (DependencyFailure e) { reply = new Reply(503, null, 0); }
            if (reply.status == 200 || reply.status == 201) {
                try { return mapper.readTree(reply.body); }
                catch (RuntimeException e) { throw new SnapshotFault(SnapshotFault.Kind.INVALID); }
            }
            if (reply.status == 410) throw new SnapshotFault(SnapshotFault.Kind.EXPIRED);
            if (reply.status == 401) {
                if (refreshed) throw new SnapshotFault(SnapshotFault.Kind.AUTHORIZATION);
                clients.invalidateFactsToken(); refreshed = true;
            } else if (reply.status == 403 || reply.status == 404) throw new SnapshotFault(SnapshotFault.Kind.AUTHORIZATION);
            else if (reply.status != 429 && reply.status < 500) throw new SnapshotFault(SnapshotFault.Kind.INVALID);
            if (attempt < 2) sleep.accept(Math.max(reply.retryMillis, (attempt + 1L) * 1000)
                    + ThreadLocalRandom.current().nextLong(101));
        }
        throw new SnapshotFault(SnapshotFault.Kind.UNAVAILABLE);
    }
    private static void shape(JsonNode node, Set<String> fields) { require(node != null && node.isObject() && node.propertyNames().equals(fields)); }
    private static void envelope(JsonNode node) {
        for (String field : MANIFEST) {
            JsonNode value = node.path(field);
            if (field.equals("schemaVersion") || field.equals("totalClients")) require(value.isIntegralNumber() && value.canConvertToInt());
            else require(value.isString());
        }
    }
    private <T> T convert(JsonNode node, Class<T> type) {
        try { return mapper.treeToValue(node, type); }
        catch (RuntimeException e) { throw new SnapshotFault(SnapshotFault.Kind.INVALID); }
    }
    private static long retryDelay(String value) {
        if (value.matches("[0-9]+")) return value.length() > 6 ? 5000 : Math.min(5000, Long.parseLong(value) * 1000);
        try { return Math.max(0, Math.min(5000, java.time.Duration.between(java.time.Instant.now(),
                java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis())); }
        catch (RuntimeException e) { return 0; }
    }
    private static final class Retryable extends DependencyFailure {
        private final Reply reply;
        Retryable(Reply reply) { super("Snapshot source unavailable"); this.reply = reply; }
    }
    private record Reply(int status, byte[] body, long retryMillis) { }
}
