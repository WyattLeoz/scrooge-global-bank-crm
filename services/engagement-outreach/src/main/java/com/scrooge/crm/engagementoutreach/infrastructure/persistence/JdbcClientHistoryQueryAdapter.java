package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptFilter;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryQueryPort;
import com.scrooge.crm.engagementoutreach.domain.history.TimelineEntry;
import com.scrooge.crm.engagementoutreach.domain.history.TimelineType;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Attempt history and timeline queries. Attempt numbers are computed by a window function
 * over the client's whole history before filters apply, so a filtered page still shows "3rd
 * attempt" correctly, and a backdated insert renumbers everything after it.
 */
@Repository
class JdbcClientHistoryQueryAdapter implements ClientHistoryQueryPort {

    private static final String NUMBERED_ATTEMPTS = """
            WITH numbered AS (
                SELECT a.*, c.name AS campaign_name,
                       CASE WHEN a.direction = 'OUTBOUND' AND a.campaign_id IS NOT NULL THEN
                            CAST(ROW_NUMBER() OVER (PARTITION BY a.campaign_id, a.direction
                                                    ORDER BY a.occurred_at, a.attempt_id) AS int)
                       END AS attempt_number
                FROM contact_attempt a
                LEFT JOIN campaign c ON c.campaign_id = a.campaign_id
                WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity) AND (a.campaign_id IS NULL OR c.legal_entity_id = :entity) AND a.client_id = :clientId
            )
            """;
    private static final String ATTEMPT_FILTERS = """
            WHERE (CAST(:campaignId AS uuid) IS NULL OR campaign_id = :campaignId)
              AND (CAST(:outcome AS varchar) IS NULL OR outcome = :outcome)
              AND (CAST(:channel AS varchar) IS NULL OR channel = :channel)
              AND (CAST(:from AS timestamptz) IS NULL OR occurred_at >= :from)
              AND (CAST(:to AS timestamptz) IS NULL OR occurred_at < :to)
            """;

    /** One SELECT per timeline type, all with the same columns. Types come from an enum, never from input text. */
    private static final Map<TimelineType, String> TIMELINE_PARTS = new EnumMap<>(Map.of(
            TimelineType.ATTEMPT, """
                    SELECT 'ATTEMPT' AS type, a.occurred_at AS at, a.attempt_id AS ref_id,
                           a.direction || ' ' || a.channel || ' · ' || a.outcome AS title, c.name AS detail
                    FROM contact_attempt a LEFT JOIN campaign c ON c.campaign_id = a.campaign_id
                    WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity) AND (a.campaign_id IS NULL OR c.legal_entity_id = :entity) AND a.client_id = :clientId""",
            TimelineType.TRANSITION, """
                    SELECT 'TRANSITION', t.occurred_at, t.transition_id, t.from_state || ' → ' || t.to_state,
                           t.reason_text
                    FROM engagement_transition t WHERE t.client_id = :clientId""",
            TimelineType.CALLBACK, """
                    SELECT 'CALLBACK', cb.due_at, cb.callback_id, 'Callback ' || cb.status, c.name
                    FROM scheduled_callback cb LEFT JOIN campaign c ON c.campaign_id = cb.campaign_id
                    WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = cb.client_id AND s.legal_entity_id = :entity) AND (cb.campaign_id IS NULL OR c.legal_entity_id = :entity) AND cb.client_id = :clientId""",
            TimelineType.CLOSURE, """
                    SELECT 'CLOSURE', cl.closed_at, cl.closure_id, 'Closed: ' || cl.reason, NULL
                    FROM client_closure cl WHERE cl.client_id = :clientId
                    UNION ALL
                    SELECT 'CLOSURE', cl.reopened_at, cl.closure_id, 'Reopened', cl.reopen_reason
                    FROM client_closure cl WHERE cl.client_id = :clientId AND cl.reopened_at IS NOT NULL"""));

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcClientHistoryQueryAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public Page<AttemptView> attempts(UUID clientId, AttemptFilter filter, Pageable page) {
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity())
                .addValue("campaignId", filter.campaignId(), Types.OTHER)
                .addValue("outcome", filter.outcome() == null ? null : filter.outcome().name(), Types.VARCHAR)
                .addValue("channel", filter.channel() == null ? null : filter.channel().name(), Types.VARCHAR)
                .addValue("from", offset(filter.from()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("to", offset(filter.to()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("limit", page.getPageSize())
                .addValue("offset", page.getOffset());
        Long total = jdbc.queryForObject(NUMBERED_ATTEMPTS + "SELECT COUNT(*) FROM numbered " + ATTEMPT_FILTERS,
                params, Long.class);
        List<AttemptView> items = jdbc.query(NUMBERED_ATTEMPTS + "SELECT * FROM numbered " + ATTEMPT_FILTERS
                + " ORDER BY occurred_at DESC, attempt_id DESC LIMIT :limit OFFSET :offset", params, this::attempt);
        return new PageImpl<>(items, page, total == null ? 0 : total);
    }

    @Override
    public AttemptView attempt(UUID clientId, UUID attemptId) {
        return jdbc.queryForObject(NUMBERED_ATTEMPTS + "SELECT * FROM numbered WHERE attempt_id = :attemptId",
                new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity()).addValue("attemptId", attemptId), this::attempt);
    }

    @Override
    public Page<TimelineEntry> timeline(UUID clientId, Set<TimelineType> types, Pageable page) {
        String union = types.stream().sorted().map(TIMELINE_PARTS::get).collect(Collectors.joining("\nUNION ALL\n"));
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity())
                .addValue("limit", page.getPageSize())
                .addValue("offset", page.getOffset());
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM (" + union + ") entries", params, Long.class);
        List<TimelineEntry> items = jdbc.query("SELECT * FROM (" + union + ") entries"
                + " ORDER BY at DESC, ref_id DESC LIMIT :limit OFFSET :offset", params, (rs, row) -> new TimelineEntry(
                TimelineType.valueOf(rs.getString("type")), instant(rs, "at"), rs.getObject("ref_id", UUID.class),
                rs.getString("title"), rs.getString("detail")));
        return new PageImpl<>(items, page, total == null ? 0 : total);
    }

    private AttemptView attempt(ResultSet rs, int row) throws SQLException {
        Array overrides = rs.getArray("rule_override_codes");
        return new AttemptView(
                rs.getObject("attempt_id", UUID.class),
                instant(rs, "occurred_at"),
                instant(rs, "recorded_at"),
                rs.getString("agent_id"),
                Direction.valueOf(rs.getString("direction")),
                Channel.valueOf(rs.getString("channel")),
                Purpose.valueOf(rs.getString("purpose")),
                rs.getObject("campaign_id", UUID.class),
                rs.getString("campaign_name"),
                rs.getObject("attempt_number", Integer.class),
                Outcome.valueOf(rs.getString("outcome")),
                rs.getObject("duration_sec", Integer.class),
                rs.getString("notes"),
                instant(rs, "callback_at"),
                rs.getObject("priority_score_at_contact", Integer.class),
                rs.getString("priority_tier_at_contact"),
                overrides == null ? List.of() : Arrays.asList((String[]) overrides.getArray()));
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
