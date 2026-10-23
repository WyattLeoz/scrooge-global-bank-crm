package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.SeedFixture;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * The membership engine on the demo seed: every story client's statuses and scores match the
 * fixture's expectations, and the compliance invariant holds (spec QA-S3).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "crm.outreach.demo.seed-on-startup=true")
class MembershipServiceIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID TAN = story(1);
    private static final UUID DANIEL = story(8);
    private static final UUID NURUL = story(7);
    private static final UUID FD = UUID.fromString("ca000000-0000-4000-8000-000000000001");
    private static final UUID BUSINESS = UUID.fromString("ca000000-0000-4000-8000-000000000002");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");
    private static final UUID SAVINGS_BOOSTER = UUID.fromString("ca000000-0000-4000-8000-000000000004");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private MembershipService memberships;
    @Autowired
    private BusinessCalendar calendar;

    private static UUID story(int n) {
        return UUID.fromString("5e1e0000-0000-4000-8000-%012d".formatted(n));
    }

    private Map<String, Object> row(UUID campaignId, UUID clientId) {
        return jdbc.queryForMap("SELECT * FROM campaign_membership WHERE campaign_id = ? AND client_id = ?",
                campaignId, clientId);
    }

    @Test
    void everyStoryClientMatchesItsExpectedMembershipsAndScores() throws Exception {
        SeedFixture fixture;
        try (var in = new ClassPathResource(SeedFixture.LOCATION).getInputStream()) {
            fixture = json.readValue(in, SeedFixture.class);
        }

        assertThat(fixture.expectations()).filteredOn(e -> e.story() != null).allSatisfy(expected -> {
            expected.memberships().forEach((campaign, status) -> assertThat(statusOf(expected.clientId(), campaign))
                    .as("%s in %s", expected.story(), campaign).isEqualTo(status.name()));
            expected.scores().forEach((campaign, score) -> assertThat(jdbc.queryForObject("""
                    SELECT m.priority_score FROM campaign_membership m JOIN campaign c USING (campaign_id)
                    WHERE m.client_id = ? AND c.name = ?""", Integer.class, expected.clientId(), campaign))
                    .as("%s score in %s", expected.story(), campaign).isEqualTo(score));
        });
    }

    @Test
    void tanIsTheTopFixedDepositLeadAndAlsoInReactivation() {
        Map<String, Object> fd = row(FD, TAN);

        assertThat(fd.get("status")).isEqualTo("ELIGIBLE");
        assertThat(fd.get("priority_score")).isEqualTo(85);
        assertThat(fd.get("priority_tier")).isEqualTo("HIGH");
        assertThat(fd.get("reasons").toString()).contains("Converted in Savings Booster Q1", "Opened with SGD 50,000+");
        assertThat(fd.get("first_eligible_at")).isNotNull();
        assertThat(row(REACTIVATION, TAN).get("status")).isEqualTo("ELIGIBLE");
    }

    @Test
    void danielDeclinedTheFixedDepositAndIsInCooldownElsewhere() {
        assertThat(row(FD, DANIEL).get("status")).isEqualTo("DECLINED");
        Map<String, Object> business = row(BUSINESS, DANIEL);
        assertThat(business.get("status")).isEqualTo("LIMITED");
        assertThat(business.get("status_reason").toString()).startsWith("Said not interested recently");
        assertThat(business.get("available_from")).isEqualTo(jdbc.queryForObject(
                "SELECT cooldown_until FROM engagement_state WHERE client_id = ?", Object.class, DANIEL));
    }

    @Test
    void nurulIsEligibleWithHerPhoneSuppressed() {
        assertThat(row(FD, NURUL).get("status")).isEqualTo("ELIGIBLE");
        assertThat(jdbc.queryForList("SELECT channel FROM channel_suppression WHERE client_id = ?", String.class, NURUL))
                .containsExactly("PHONE");
    }

    @Test
    void noClosedOrUnreachableClientIsEverEligible() {
        // Compliance invariant (QA-S3): such a client must never appear in any list.
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_membership m JOIN engagement_state e USING (client_id)
                WHERE e.state IN ('CLOSED', 'UNREACHABLE') AND m.status <> 'SUPPRESSED'""", Integer.class)).isZero();
    }

    @Test
    void everyClientHasARowInEveryRunningCampaignOnly() {
        // FD, Business and Reactivation are running; Savings Booster has ended and Young Savers is a draft.
        List<Map<String, Object>> perCampaign = jdbc.queryForList(
                "SELECT campaign_id, COUNT(*) AS n FROM campaign_membership GROUP BY campaign_id");

        assertThat(perCampaign).hasSize(3).allSatisfy(r -> assertThat(r.get("n")).isEqualTo(60L));
    }

    @Test
    void unscoredStatusesCarryNoScore() {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_membership
                WHERE (status IN ('SUPPRESSED', 'INELIGIBLE')) = (priority_score IS NOT NULL)""", Integer.class)).isZero();
    }

    @Test
    void savingsBoosterAttemptsCarryThePriorityTheyWereMadeAt() {
        // Tan's two Savings Booster contacts were made while she was still ACTIVE, with no prior conversion.
        List<Map<String, Object>> tan = jdbc.queryForList("""
                SELECT outcome, priority_score_at_contact, priority_tier_at_contact FROM contact_attempt
                WHERE client_id = ? AND campaign_id = ? ORDER BY occurred_at""", TAN, SAVINGS_BOOSTER);

        assertThat(tan).extracting(r -> r.get("outcome")).containsExactly("INTERESTED", "CONVERTED");
        assertThat(tan).allSatisfy(r -> assertThat(r.get("priority_score_at_contact")).isNotNull());
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT priority_tier_at_contact FROM contact_attempt WHERE campaign_id = ?""", String.class,
                SAVINGS_BOOSTER)).isNotEmpty();
    }

    @Test
    void recomputingACampaignChangesNoStatus() {
        String before = statuses(BUSINESS);

        int evaluated = memberships.recomputeForCampaign(BUSINESS, calendar.now());

        assertThat(evaluated).isEqualTo(60);
        assertThat(statuses(BUSINESS)).isEqualTo(before);
        assertThat(memberships.recomputeForCampaign(SAVINGS_BOOSTER, calendar.now())).isZero();
    }

    private String statusOf(UUID clientId, String campaignName) {
        return jdbc.queryForObject("""
                SELECT m.status FROM campaign_membership m JOIN campaign c USING (campaign_id)
                WHERE m.client_id = ? AND c.name = ?""", String.class, clientId, campaignName);
    }

    private String statuses(UUID campaignId) {
        return jdbc.queryForObject("""
                SELECT string_agg(status, ',' ORDER BY client_id) FROM campaign_membership WHERE campaign_id = ?""",
                String.class, campaignId);
    }
}
