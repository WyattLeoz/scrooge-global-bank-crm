package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.stats.StatsPort;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Campaign statistics as SQL aggregates (ix_attempt_campaign, ix_membership_queue). */
@Repository
class JdbcStatsAdapter implements StatsPort {

    /** The campaign's attempts, optionally one agent's, optionally within [from, to). */
    private static final String ATTEMPTS = """
            WITH a AS (
                SELECT a0.* FROM contact_attempt a0
                WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a0.client_id AND s.legal_entity_id = :entity)
                  AND EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a0.campaign_id AND c.legal_entity_id = :entity) AND campaign_id = :campaignId
                  AND (CAST(:agentId AS varchar) IS NULL OR agent_id = :agentId)
                  AND (CAST(:from AS timestamptz) IS NULL OR occurred_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR occurred_at < :to)
            )
            """;
    private static final String MEMBERSHIPS = """
            SELECT COUNT(*) FILTER (WHERE first_eligible_at IS NOT NULL) AS targeted,
                   COUNT(*) FILTER (WHERE status = 'ELIGIBLE')           AS eligible_now,
                   COUNT(*) FILTER (WHERE status = 'CAPPED')             AS capped,
                   COUNT(*) FILTER (WHERE status = 'LIMITED')            AS limited,
                   COUNT(*) FILTER (WHERE status = 'DECLINED')           AS declined,
                   COUNT(*) FILTER (WHERE status = 'SUPPRESSED')         AS suppressed
            FROM campaign_membership m
            WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = m.client_id AND s.legal_entity_id = :entity)
              AND EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = m.campaign_id AND c.legal_entity_id = :entity) AND campaign_id = :campaignId AND (CAST(:agentId AS varchar) IS NULL OR owning_agent_id = :agentId)
            """;
    private static final String CLIENT_OUTCOMES = ATTEMPTS + """
            , conv AS (SELECT client_id, MIN(occurred_at) AS conv_at FROM a WHERE outcome = 'CONVERTED' GROUP BY client_id)
            SELECT a.client_id, s.date_of_birth,
                   bool_or(a.direction = 'OUTBOUND')                                   AS contacted,
                   bool_or(a.direction = 'OUTBOUND' AND a.outcome <> 'NO_ANSWER')      AS reached,
                   bool_or(a.outcome IN ('INTERESTED', 'CONVERTED'))                   AS interested,
                   bool_or(a.outcome = 'CONVERTED')                                    AS converted,
                   (array_agg(a.priority_tier_at_contact ORDER BY a.occurred_at, a.attempt_id)
                        FILTER (WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign cc WHERE cc.campaign_id = a.campaign_id AND cc.legal_entity_id = :entity)) AND a.direction = 'OUTBOUND'))[1]                    AS first_tier,
                   (array_agg(a.agent_id ORDER BY a.occurred_at, a.attempt_id)
                        FILTER (WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign cc WHERE cc.campaign_id = a.campaign_id AND cc.legal_entity_id = :entity)) AND a.direction = 'OUTBOUND'))[1]                    AS first_agent,
                   (array_agg(a.channel ORDER BY a.occurred_at, a.attempt_id)
                        FILTER (WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign cc WHERE cc.campaign_id = a.campaign_id AND cc.legal_entity_id = :entity)) AND a.direction = 'OUTBOUND'))[1]                    AS first_channel,
                   COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign cc WHERE cc.campaign_id = a.campaign_id AND cc.legal_entity_id = :entity)) AND a.direction = 'OUTBOUND' AND a.occurred_at <= conv.conv_at)
                                                                                       AS attempts_to_convert
            FROM a
            JOIN client_profile_snapshot s ON s.client_id = a.client_id
            LEFT JOIN conv ON conv.client_id = a.client_id
            GROUP BY a.client_id, s.date_of_birth
            """;
    private static final String RULE_OVERRIDES = ATTEMPTS + """
            SELECT code, COUNT(*) AS n FROM a, unnest(a.rule_override_codes) AS code GROUP BY code
            """;
    private static final String OUTBOUND_AFTER_CLOSURE = """
            SELECT COUNT(*) FROM contact_attempt a
            JOIN client_closure c ON c.client_id = a.client_id
            WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign cc WHERE cc.campaign_id = a.campaign_id AND cc.legal_entity_id = :entity)) AND a.direction = 'OUTBOUND'
              AND a.occurred_at >= c.closed_at
              AND (c.reopened_at IS NULL OR a.occurred_at < c.reopened_at)
              AND (c.source_attempt_id IS NULL OR a.attempt_id <> c.source_attempt_id)
              AND (CAST(:campaignId AS uuid) IS NULL OR a.campaign_id = :campaignId)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcStatsAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public MembershipCounts memberships(UUID campaignId, String agentId) {
        return jdbc.queryForObject(MEMBERSHIPS, params(campaignId, agentId, null, null), (rs, row) ->
                new MembershipCounts(rs.getLong("targeted"), rs.getLong("eligible_now"), rs.getLong("capped"),
                        rs.getLong("limited"), rs.getLong("declined"), rs.getLong("suppressed")));
    }

    @Override
    public List<ClientOutcome> clientOutcomes(UUID campaignId, String agentId, Instant from, Instant to) {
        return jdbc.query(CLIENT_OUTCOMES, params(campaignId, agentId, from, to), (rs, row) -> {
            String channel = rs.getString("first_channel");
            return new ClientOutcome(
                    rs.getObject("client_id", UUID.class),
                    rs.getObject("date_of_birth", LocalDate.class),
                    rs.getBoolean("contacted"),
                    rs.getBoolean("reached"),
                    rs.getBoolean("interested"),
                    rs.getBoolean("converted"),
                    rs.getString("first_tier"),
                    rs.getString("first_agent"),
                    channel == null ? null : Channel.valueOf(channel),
                    rs.getInt("attempts_to_convert"));
        });
    }

    @Override
    public Map<String, Long> ruleOverrides(UUID campaignId, String agentId, Instant from, Instant to) {
        Map<String, Long> counts = new TreeMap<>();
        jdbc.query(RULE_OVERRIDES, params(campaignId, agentId, from, to), rs -> {
            counts.put(rs.getString("code"), rs.getLong("n"));
        });
        return counts;
    }

    @Override
    public long outboundAfterClosure(UUID campaignId) {
        Long count = jdbc.queryForObject(OUTBOUND_AFTER_CLOSURE,
                new MapSqlParameterSource().addValue("entity", entity.entity()).addValue("campaignId", campaignId, Types.OTHER), Long.class);
        return count == null ? 0 : count;
    }

    private MapSqlParameterSource params(UUID campaignId, String agentId, Instant from, Instant to) {
        return new MapSqlParameterSource("campaignId", campaignId).addValue("entity", entity.entity())
                .addValue("agentId", agentId, Types.VARCHAR)
                .addValue("from", from == null ? null : from.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("to", to == null ? null : to.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
