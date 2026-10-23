package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementFacts.OpenClosure;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementFactsPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The engagement aggregates as three indexed queries (ix_attempt_client, uq_closure_open). */
@Repository
class JdbcEngagementFactsAdapter implements EngagementFactsPort {

    private static final String ACTIVITY = """
            SELECT s.relationship_start,
                   MAX(a.occurred_at) FILTER (WHERE a.outcome <> 'NO_ANSWER')     AS last_reached,
                   MAX(a.occurred_at) FILTER (WHERE a.direction = 'INBOUND')      AS last_inbound,
                   MAX(a.occurred_at)                                             AS last_attempt,
                   MAX(a.occurred_at) FILTER (WHERE a.outcome = 'NOT_INTERESTED') AS last_not_interested
            FROM client_profile_snapshot s
            LEFT JOIN contact_attempt a ON a.client_id = s.client_id
                 AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a.campaign_id AND c.legal_entity_id = :entity))
                 AND (CAST(:asOf AS timestamptz) IS NULL OR a.occurred_at < :asOf)
            WHERE s.legal_entity_id = :entity AND s.client_id = :clientId
            GROUP BY s.relationship_start
            """;
    private static final String OPEN_CLOSURE = """
            SELECT reason, closed_at FROM client_closure
            WHERE client_id = :clientId AND reopened_at IS NULL
              AND (CAST(:asOf AS timestamptz) IS NULL OR closed_at < :asOf)
            """;
    private static final String UNANSWERED_CALLS = """
            SELECT COUNT(*) FROM contact_attempt a
            WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity)
              AND (a.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = a.campaign_id AND c.legal_entity_id = :entity)) AND client_id = :clientId AND direction = 'OUTBOUND' AND channel = 'PHONE' AND outcome = 'NO_ANSWER'
              AND occurred_at >= :since
              AND (CAST(:asOf AS timestamptz) IS NULL OR occurred_at < :asOf)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcEngagementFactsAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public Optional<Activity> activity(UUID clientId, Instant asOf) {
        MapSqlParameterSource params = params(clientId, asOf);
        OpenClosure closure = jdbc.query(OPEN_CLOSURE, params, rs -> rs.next()
                ? new OpenClosure(ClosureReason.valueOf(rs.getString("reason")), instant(rs, "closed_at"))
                : null);
        return jdbc.query(ACTIVITY, params, (rs, row) -> new Activity(
                        rs.getObject("relationship_start", LocalDate.class),
                        instant(rs, "last_reached"),
                        instant(rs, "last_inbound"),
                        instant(rs, "last_attempt"),
                        instant(rs, "last_not_interested"),
                        closure))
                .stream().findFirst();
    }

    @Override
    public int unansweredCallsSince(UUID clientId, Instant since, Instant asOf) {
        Integer count = jdbc.queryForObject(UNANSWERED_CALLS,
                params(clientId, asOf).addValue("since", since.atOffset(ZoneOffset.UTC)), Integer.class);
        return count == null ? 0 : count;
    }

    private MapSqlParameterSource params(UUID clientId, Instant asOf) {
        return new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity())
                .addValue("asOf", asOf == null ? null : asOf.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
