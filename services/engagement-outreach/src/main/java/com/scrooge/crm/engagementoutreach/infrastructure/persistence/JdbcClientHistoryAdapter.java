package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientHistoryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Detail reads for one client, on ix_attempt_client and the per-client indexes. */
@Repository
class JdbcClientHistoryAdapter implements ClientHistoryPort {

    private static final String ATTEMPTS = """
            SELECT a.attempt_id, a.campaign_id, c.name AS campaign_name, c.product AS campaign_product,
                   a.direction, a.channel, a.outcome, a.occurred_at
            FROM contact_attempt a
            LEFT JOIN campaign c ON c.campaign_id = a.campaign_id
            WHERE EXISTS (SELECT 1 FROM client_profile_snapshot s WHERE s.client_id = a.client_id AND s.legal_entity_id = :entity) AND (a.campaign_id IS NULL OR c.legal_entity_id = :entity) AND a.client_id = :clientId AND a.occurred_at >= :from
              AND (CAST(:before AS timestamptz) IS NULL OR a.occurred_at < :before)
            ORDER BY a.occurred_at, a.attempt_id
            """;
    private static final String SUPPRESSED = """
            SELECT channel FROM channel_suppression
            WHERE client_id = :clientId AND created_at <= :now AND (expires_at IS NULL OR expires_at > :now)
            """;
    private static final String OPEN_CALLBACK = """
            SELECT due_at FROM scheduled_callback cb WHERE client_id = :clientId AND status = 'OPEN'
              AND (cb.campaign_id IS NULL OR EXISTS (SELECT 1 FROM campaign c WHERE c.campaign_id = cb.campaign_id AND c.legal_entity_id = :entity))
            """;
    private static final String OPEN_CLOSURE = """
            SELECT closed_at FROM client_closure WHERE client_id = :clientId AND reopened_at IS NULL
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcClientHistoryAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public List<HistoryAttempt> attempts(UUID clientId, Instant from, Instant before) {
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity())
                .addValue("from", from.atOffset(ZoneOffset.UTC))
                .addValue("before", before == null ? null : before.atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.query(ATTEMPTS, params, (rs, row) -> {
            String product = rs.getString("campaign_product");
            return new HistoryAttempt(
                    rs.getObject("attempt_id", UUID.class),
                    rs.getObject("campaign_id", UUID.class),
                    rs.getString("campaign_name"),
                    product == null ? null : Product.valueOf(product),
                    Direction.valueOf(rs.getString("direction")),
                    Channel.valueOf(rs.getString("channel")),
                    Outcome.valueOf(rs.getString("outcome")),
                    instant(rs, "occurred_at"));
        });
    }

    @Override
    public ContactState contactState(UUID clientId, Instant now) {
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId).addValue("entity", entity.entity())
                .addValue("now", now.atOffset(ZoneOffset.UTC));
        EnumSet<Channel> suppressed = EnumSet.noneOf(Channel.class);
        jdbc.query(SUPPRESSED, params, rs -> {
            suppressed.add(Channel.valueOf(rs.getString("channel")));
        });
        Instant callbackDue = jdbc.query(OPEN_CALLBACK, params, rs -> rs.next() ? instant(rs, "due_at") : null);
        Instant closedAt = jdbc.query(OPEN_CLOSURE, params, rs -> rs.next() ? instant(rs, "closed_at") : null);
        return new ContactState(suppressed, callbackDue, closedAt);
    }

    @Override
    public List<com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt> dispatches(UUID clientId) {
        return jdbc.query("SELECT d.reserved_at,d.campaign_id FROM outreach_workflow_dispatch d JOIN campaign c USING(campaign_id) WHERE d.client_id=:clientId AND c.legal_entity_id=:entity",
                new MapSqlParameterSource("clientId",clientId).addValue("entity",entity.entity()),
                (rs,row) -> new com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt(instant(rs,"reserved_at"),rs.getObject("campaign_id",UUID.class)));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
