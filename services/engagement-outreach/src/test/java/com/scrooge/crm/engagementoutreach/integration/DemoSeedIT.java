package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoSeedLoader;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.SeedFixture;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Loads the seed at startup, as demo mode does, and checks that the real engine derives what
 * the fixture expects for every client. The expectations come from the generator's own,
 * independent re-implementation of spec §6, so this also cross-checks the two.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "crm.outreach.demo.seed-on-startup=true")
class DemoSeedIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Autowired
    private DemoSeedLoader loader;
    @Autowired
    private ClientEngagementRepository engagements;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private SeedFixture fixture() throws Exception {
        try (var in = new org.springframework.core.io.ClassPathResource(SeedFixture.LOCATION).getInputStream()) {
            return json.readValue(in, SeedFixture.class);
        }
    }

    @Test
    void everyClientDerivesToItsExpectedState() throws Exception {
        Map<UUID, ClientEngagement> derived = engagements.findAll().stream()
                .collect(Collectors.toMap(ClientEngagement::getClientId, Function.identity()));
        SeedFixture fixture = fixture();

        assertThat(derived).hasSize(fixture.clients().size());
        assertThat(fixture.expectations()).allSatisfy(expected -> {
            ClientEngagement actual = derived.get(expected.clientId());
            String who = expected.story() != null ? expected.story() : expected.clientId().toString();
            assertThat(actual.getState()).as(who).isEqualTo(expected.state());
            assertThat(actual.getFailedAttemptsSinceDormant()).as(who + " failures")
                    .isEqualTo(expected.failedAttemptsSinceDormant());
        });
    }

    @Test
    void storyClientsHaveTheirScriptedSetUp() {
        assertThat(jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id = ?", String.class,
                UUID.fromString("5e1e0000-0000-4000-8000-000000000010"))).isEqualTo("UNREACHABLE");  // Hafiz
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM scheduled_callback WHERE status = 'OPEN' AND client_id IN (?, ?)""",
                Integer.class, UUID.fromString("5e1e0000-0000-4000-8000-000000000004"),
                UUID.fromString("5e1e0000-0000-4000-8000-000000000005"))).isEqualTo(2);              // Siti, Marcus
        assertThat(jdbc.queryForObject("SELECT channel FROM channel_suppression WHERE client_id = ?", String.class,
                UUID.fromString("5e1e0000-0000-4000-8000-000000000007"))).isEqualTo("PHONE");        // Nurul
        // Priority at contact is replayed for campaign attempts only; the fixture carries none.
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM contact_attempt WHERE campaign_id IS NULL AND priority_score_at_contact IS NOT NULL""",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM contact_attempt WHERE campaign_id IS NOT NULL AND priority_score_at_contact IS NULL""",
                Integer.class)).isZero();
    }

    @Test
    void datesAreShiftedSoTheDemoLooksTheSameEveryDay() {
        // Marcus's callback is due "today at 16:00 SGT" in the fixture, whatever day the seed is loaded.
        Boolean dueToday = jdbc.queryForObject("""
                SELECT (due_at AT TIME ZONE 'Asia/Singapore')::date = (now() AT TIME ZONE 'Asia/Singapore')::date
                FROM scheduled_callback WHERE client_id = ?""", Boolean.class,
                UUID.fromString("5e1e0000-0000-4000-8000-000000000005"));
        assertThat(dueToday).isTrue();
    }

    @Test
    void loadingAgainChangesNothing() {
        int attempts = count("contact_attempt");
        int transitions = count("engagement_transition");
        Map<String, Object> states = jdbc.queryForMap("SELECT string_agg(state, ',' ORDER BY client_id) AS s FROM engagement_state");

        DemoSeedLoader.LoadReport report = loader.load();

        assertThat(report).isEqualTo(new DemoSeedLoader.LoadReport(0, 0, 0, 0, 0, 0, 0, 0, 0));
        assertThat(count("contact_attempt")).isEqualTo(attempts);
        assertThat(count("engagement_transition")).isEqualTo(transitions);
        assertThat(jdbc.queryForMap("SELECT string_agg(state, ',' ORDER BY client_id) AS s FROM engagement_state"))
                .isEqualTo(states);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
