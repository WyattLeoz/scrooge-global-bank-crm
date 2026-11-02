package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.OutcomeChannelPolicy;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the committed fixture without a database. CI does not run the generator; this is what
 * catches a hand edit or a stale file.
 */
class SeedFixtureTest {

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    private static final String BEN = "b2222222-2222-4222-8222-222222222222";

    private static SeedFixture fixture;
    private static JsonNode tree;

    @BeforeAll
    static void read() throws IOException {
        try (InputStream in = new ClassPathResource(SeedFixture.LOCATION).getInputStream()) {
            tree = STRICT.readTree(in);
        }
        fixture = STRICT.treeToValue(tree, SeedFixture.class);
    }

    @Test
    void parsesStrictlyAndMatchesWhatTheLoaderReads() {
        assertThat(fixture.anchor()).isNotNull();
        assertThat(SeedFixture.read()).isEqualTo(fixture);
    }

    @Test
    void holdsNoClientFacts() {
        List<String> keys = new ArrayList<>();
        collectKeys(tree, keys);
        assertThat(keys).doesNotContain("displayName", "name.first", "dateOfBirth", "campaignId", "campaigns",
                "priorityScore", "state");
        tree.path("clients").values().forEach(client ->
                assertThat(client.propertyNames()).containsExactlyInAnyOrder("clientId", "owningAgentId"));
    }

    @Test
    void mayaHasSixteenClientsAndBenEight() {
        Map<String, Long> perAgent = fixture.clients().stream()
                .collect(Collectors.groupingBy(SeedFixture.Client::owningAgentId, Collectors.counting()));
        assertThat(perAgent).containsExactlyInAnyOrderEntriesOf(Map.of(MAYA, 16L, BEN, 8L));
    }

    @Test
    void idsAreUnique() {
        assertUnique(fixture.clients(), SeedFixture.Client::clientId);
        assertUnique(fixture.attempts(), SeedFixture.Attempt::attemptId);
        assertUnique(fixture.closures(), SeedFixture.Closure::closureId);
        assertUnique(fixture.callbacks(), SeedFixture.Callback::callbackId);
    }

    @Test
    void everyAttemptSatisfiesTheSchemaRulesAndBelongsToTheOwner() {
        Map<UUID, String> owners = fixture.owners();
        assertThat(fixture.attempts()).allSatisfy(a -> {
            assertThat(owners.get(a.clientId())).isEqualTo(a.agentId());
            assertThat(a.purpose()).isIn(Purpose.RELATIONSHIP, Purpose.SERVICE);
            assertThat(OutcomeChannelPolicy.isValid(a.direction(), a.channel(), a.outcome())).isTrue();
            assertThat(a.callbackAt() != null).isEqualTo(a.outcome().name().equals("CALLBACK_REQUESTED"));
            assertThat(a.occurredAt()).isBefore(fixture.anchor().atStartOfDay(java.time.ZoneId.of("Asia/Singapore"))
                    .toInstant());
        });
    }

    @Test
    void everyCallbackComesFromItsRequestAndAClientHasAtMostOneOpen() {
        Map<UUID, SeedFixture.Attempt> attempts = fixture.attempts().stream()
                .collect(Collectors.toMap(SeedFixture.Attempt::attemptId, Function.identity()));
        assertThat(fixture.callbacks()).allSatisfy(callback -> {
            SeedFixture.Attempt source = attempts.get(callback.sourceAttemptId());
            assertThat(source.callbackAt()).isEqualTo(callback.dueAt());
            assertThat(source.agentId()).isEqualTo(callback.agentId());
        });
        assertUnique(fixture.callbacks().stream().filter(c -> c.status() == CallbackStatus.OPEN).toList(),
                SeedFixture.Callback::clientId);
    }

    @Test
    void demoAccessFollowsTheSeedsOwners() {
        var access = DemoClientAccessAdapter.fromSeed();
        UUID mayas = fixture.clients().stream().filter(c -> c.owningAgentId().equals(MAYA)).findFirst()
                .orElseThrow().clientId();

        for (ClientAction action : ClientAction.values()) {
            assertThat(access.allows(MAYA, mayas, action)).isTrue();
            assertThat(access.allows(BEN, mayas, action)).isFalse();
            assertThat(access.allows(MAYA, UUID.randomUUID(), action)).isFalse();
        }
    }

    private static <T> void assertUnique(List<T> rows, Function<T, ?> id) {
        Set<Object> seen = new HashSet<>();
        assertThat(rows.stream().map(id).filter(value -> !seen.add(value)).toList()).isEmpty();
    }

    private static void collectKeys(JsonNode node, List<String> keys) {
        Stream.concat(node.isObject() ? node.properties().stream().map(e -> {
            keys.add(e.getKey());
            return e.getValue();
        }) : Stream.empty(), node.isArray() ? node.values().stream() : Stream.empty())
                .forEach(child -> collectKeys(child, keys));
    }
}
