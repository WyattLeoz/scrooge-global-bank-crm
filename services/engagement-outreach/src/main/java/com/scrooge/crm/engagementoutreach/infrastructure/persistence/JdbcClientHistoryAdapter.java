package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptFilter;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryPort;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * A client's attempts in one legal entity, on ix_attempt_client. A row the previous release wrote
 * has no legal entity and counts as the configured one.
 */
@Repository
class JdbcClientHistoryAdapter implements ClientHistoryPort {

    private static final String ATTEMPTS = """
            FROM contact_attempt
            WHERE client_id = :clientId
              AND COALESCE(legal_entity_id, :entity) = :entity
              AND (CAST(:outcome AS varchar) IS NULL OR outcome = :outcome)
              AND (CAST(:channel AS varchar) IS NULL OR channel = :channel)
              AND (CAST(:from AS timestamptz) IS NULL OR occurred_at >= :from)
              AND (CAST(:to AS timestamptz) IS NULL OR occurred_at < :to)
            """;

    private final NamedParameterJdbcTemplate jdbc;

    JdbcClientHistoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Page<AttemptView> attempts(UUID clientId, String legalEntityId, AttemptFilter filter, Pageable page) {
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId)
                .addValue("entity", legalEntityId)
                .addValue("outcome", filter.outcome() == null ? null : filter.outcome().name(), Types.VARCHAR)
                .addValue("channel", filter.channel() == null ? null : filter.channel().name(), Types.VARCHAR)
                .addValue("from", offset(filter.from()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("to", offset(filter.to()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("limit", page.getPageSize())
                .addValue("offset", page.getOffset());
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + ATTEMPTS, params, Long.class);
        List<AttemptView> items = jdbc.query("SELECT * " + ATTEMPTS
                + " ORDER BY occurred_at DESC, attempt_id DESC LIMIT :limit OFFSET :offset", params, this::attempt);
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
                Outcome.valueOf(rs.getString("outcome")),
                rs.getObject("duration_sec", Integer.class),
                rs.getString("notes"),
                instant(rs, "callback_at"),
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
