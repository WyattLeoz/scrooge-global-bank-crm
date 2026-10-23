package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.queue.AgentCountsPort;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The dashboard counts as a few grouped queries per request, on the per-agent and per-client indexes. */
@Repository
class JdbcAgentCountsAdapter implements AgentCountsPort {

    /** Clients that may appear in lists: the agent's, and neither CLOSED nor UNREACHABLE. */
    private static final String LISTABLE = """
            listable AS (
                SELECT s.client_id FROM client_profile_snapshot s
                JOIN engagement_state e ON e.client_id = s.client_id
                WHERE s.legal_entity_id = :entity AND s.owning_agent_id = :agentId AND e.state NOT IN ('CLOSED', 'UNREACHABLE')
            )
            """;
    private static final String MEMBERSHIPS = "WITH " + LISTABLE + """
            SELECT m.campaign_id,
                   COUNT(*) FILTER (WHERE c.legal_entity_id = :entity AND m.status = 'ELIGIBLE')                            AS eligible,
                   COUNT(*) FILTER (WHERE c.legal_entity_id = :entity AND m.status = 'ELIGIBLE' AND m.priority_tier = 'HIGH') AS high_tier,
                   COUNT(*) FILTER (WHERE m.status = 'LIMITED')                             AS limited,
                   COUNT(*) FILTER (WHERE m.status = 'CONVERTED')                           AS converted
            FROM campaign_membership m JOIN listable l ON l.client_id = m.client_id
            JOIN campaign c ON c.campaign_id = m.campaign_id AND c.legal_entity_id = :entity
            GROUP BY m.campaign_id
            """;
    private static final String CALLBACKS = "WITH " + LISTABLE + """
            SELECT cb.campaign_id, COUNT(*) AS due
            FROM scheduled_callback cb JOIN listable l ON l.client_id = cb.client_id
            WHERE (cb.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = cb.campaign_id AND c.legal_entity_id = :entity)) AND cb.status = 'OPEN' AND cb.due_at < :endOfToday
            GROUP BY cb.campaign_id
            """;
    private static final String ATTEMPTS = """
            SELECT a.campaign_id,
                   COUNT(DISTINCT a.client_id) FILTER (WHERE a.direction = 'OUTBOUND') AS contacted,
                   COUNT(*) FILTER (WHERE a.outcome = 'CONVERTED')                  AS converted
            FROM contact_attempt a JOIN client_profile_snapshot s ON s.client_id = a.client_id
            WHERE s.legal_entity_id = :entity AND s.owning_agent_id = :agentId AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a.campaign_id AND c.legal_entity_id = :entity)) AND a.occurred_at >= :weekStart
            GROUP BY a.campaign_id
            """;
    private static final String TOTALS = "WITH " + LISTABLE + """
            SELECT
              (SELECT COUNT(DISTINCT m.client_id) FROM campaign_membership m
                 JOIN listable l ON l.client_id = m.client_id
                 JOIN campaign c ON c.campaign_id = m.campaign_id
               WHERE c.legal_entity_id = :entity AND m.status = 'ELIGIBLE' AND c.status = 'ACTIVE')                       AS eligible_clients,
              (SELECT COUNT(*) FROM scheduled_callback cb JOIN listable l ON l.client_id = cb.client_id
               WHERE (cb.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = cb.campaign_id AND c.legal_entity_id = :entity)) AND cb.status = 'OPEN' AND cb.due_at < :endOfToday)                       AS callbacks_due,
              (SELECT COUNT(DISTINCT a.client_id) FROM contact_attempt a
                 JOIN client_profile_snapshot s ON s.client_id = a.client_id
               WHERE s.legal_entity_id = :entity AND s.owning_agent_id = :agentId AND a.direction = 'OUTBOUND'
                 AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a.campaign_id AND c.legal_entity_id = :entity)) AND a.occurred_at >= :weekStart)                                            AS contacted,
              (SELECT COUNT(*) FROM contact_attempt a JOIN client_profile_snapshot s ON s.client_id = a.client_id
               WHERE s.legal_entity_id = :entity AND s.owning_agent_id = :agentId AND a.outcome = 'CONVERTED'
                 AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a.campaign_id AND c.legal_entity_id = :entity)) AND a.occurred_at >= :weekStart)                                            AS converted
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcAgentCountsAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public Map<UUID, CampaignCounts> perCampaign(String agentId, Instant endOfToday, Instant weekStart) {
        MapSqlParameterSource params = params(agentId, endOfToday, weekStart);
        Map<UUID, int[]> counts = new HashMap<>();
        jdbc.query(MEMBERSHIPS, params, rs -> {
            int[] c = counts.computeIfAbsent(rs.getObject("campaign_id", UUID.class), id -> new int[7]);
            c[0] = rs.getInt("eligible");
            c[1] = rs.getInt("high_tier");
            c[2] = rs.getInt("limited");
            c[3] = rs.getInt("converted");
        });
        jdbc.query(CALLBACKS, params, rs -> {
            UUID campaignId = rs.getObject("campaign_id", UUID.class);
            if (campaignId != null) {
                counts.computeIfAbsent(campaignId, id -> new int[7])[4] = rs.getInt("due");
            }
        });
        jdbc.query(ATTEMPTS, params, rs -> {
            UUID campaignId = rs.getObject("campaign_id", UUID.class);
            if (campaignId != null) {
                int[] c = counts.computeIfAbsent(campaignId, id -> new int[7]);
                c[5] = rs.getInt("contacted");
                c[6] = rs.getInt("converted");
            }
        });
        Map<UUID, CampaignCounts> result = new HashMap<>();
        counts.forEach((id, c) -> result.put(id, new CampaignCounts(c[0], c[1], c[2], c[3], c[4], c[5], c[6])));
        return result;
    }

    @Override
    public Totals totals(String agentId, Instant endOfToday, Instant weekStart) {
        return jdbc.queryForObject(TOTALS, params(agentId, endOfToday, weekStart), (rs, row) -> new Totals(
                rs.getInt("eligible_clients"), rs.getInt("callbacks_due"), rs.getInt("contacted"),
                rs.getInt("converted")));
    }

    private MapSqlParameterSource params(String agentId, Instant endOfToday, Instant weekStart) {
        return new MapSqlParameterSource("agentId", agentId).addValue("entity", entity.entity())
                .addValue("endOfToday", endOfToday.atOffset(ZoneOffset.UTC))
                .addValue("weekStart", weekStart.atOffset(ZoneOffset.UTC));
    }
}
