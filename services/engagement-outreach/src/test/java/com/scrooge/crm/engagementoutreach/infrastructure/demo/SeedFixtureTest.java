package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptSource;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.OutcomeChannelPolicy;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
    private static final Set<String> STORIES = Set.of("tan-wei-ling", "rajesh-kumar", "ahmad-fadzil", "siti-aminah",
            "marcus-lim", "vincent-teo", "nurul-huda", "daniel-koh", "grace-lim", "hafiz-rahman", "lim-boon-huat",
            "farah-ismail");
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
    void parsesStrictly() {
        assertThat(fixture.anchor()).isNotNull();
        assertThat(fixture.clients()).hasSize(60);
        assertThat(fixture.attempts()).isNotEmpty();
    }

    @Test
    void holdsNoScoreOrPriority() {
        // Spec 13.6: scores are computed by the engine on load, never seeded or hand-tuned.
        List<String> keys = new ArrayList<>();
        collectKeys(tree, keys);
        assertThat(keys).noneMatch(key -> key.toLowerCase().contains("priority") || key.toLowerCase().contains("score")
                && !key.equals("scores"));
    }

    @Test
    void idsAreUnique() {
        List<UUID> ids = Stream.of(
                fixture.clients().stream().map(SeedFixture.Client::clientId),
                fixture.campaigns().stream().map(SeedFixture.Campaign::campaignId),
                fixture.attempts().stream().map(SeedFixture.Attempt::attemptId),
                fixture.closures().stream().map(SeedFixture.Closure::closureId),
                fixture.callbacks().stream().map(SeedFixture.Callback::callbackId)).flatMap(s -> s).toList();

        assertThat(new HashSet<>(ids)).hasSameSizeAs(ids);
    }

    @Test
    void everyStoryClientExistsAndBelongsToMaya() {
        assertThat(fixture.clients()).filteredOn(c -> c.story() != null)
                .allMatch(c -> c.owningAgentId().equals(MAYA))
                .extracting(SeedFixture.Client::story).containsExactlyInAnyOrderElementsOf(STORIES);
    }

    @Test
    void mayaHas36ClientsAndBen24() {
        assertThat(fixture.clients()).filteredOn(c -> c.owningAgentId().equals(MAYA)).hasSize(36);
        assertThat(fixture.clients()).filteredOn(c -> c.owningAgentId().equals(BEN)).hasSize(24);
    }

    @Test
    void campaignCriteriaAreValid() {
        assertThat(fixture.campaigns()).hasSize(5).allSatisfy(campaign -> {
            CriteriaParser.parse(campaign.criteria());
            CriteriaParser.parseProductFit(campaign.productFit());
        });
    }

    @Test
    void everyAttemptSatisfiesTheSchemaRules() {
        Set<UUID> clients = new HashSet<>(fixture.clients().stream().map(SeedFixture.Client::clientId).toList());
        Set<UUID> campaigns = new HashSet<>(fixture.campaigns().stream().map(SeedFixture.Campaign::campaignId).toList());
        assertThat(fixture.attempts()).allSatisfy(a -> {
            assertThat(clients).contains(a.clientId());
            assertThat(a.campaignId() == null || campaigns.contains(a.campaignId())).isTrue();
            assertThat(OutcomeChannelPolicy.isValid(a.direction(), a.channel(), a.outcome())).isTrue();
            assertThat(a.outcome() == Outcome.CALLBACK_REQUESTED).isEqualTo(a.callbackAt() != null);
            assertThat(a.purpose() != Purpose.CAMPAIGN || a.campaignId() != null).isTrue();
            assertThat(a.purpose() != Purpose.SERVICE || a.campaignId() == null).isTrue();
            assertThat(a.direction() == Direction.INBOUND).isEqualTo(a.purpose() == Purpose.SERVICE);
            assertThat(a.occurredAt()).isBefore(fixture.anchor().atStartOfDay(java.time.ZoneId.of("Asia/Singapore"))
                    .toInstant());
        });
        assertThat(AttemptSource.DEMO_SEED).isNotNull();
    }

    @Test
    void everyClientHasAnExpectedState() {
        assertThat(fixture.expectations()).extracting(SeedFixture.Expectation::clientId)
                .containsExactlyInAnyOrderElementsOf(fixture.clients().stream().map(SeedFixture.Client::clientId).toList());
    }

    private static void collectKeys(JsonNode node, List<String> keys) {
        if (node.isObject()) {
            for (var entry : node.properties()) {
                keys.add(entry.getKey());
                collectKeys(entry.getValue(), keys);
            }
        } else if (node.isArray()) {
            node.values().forEach(child -> collectKeys(child, keys));
        }
    }
}
