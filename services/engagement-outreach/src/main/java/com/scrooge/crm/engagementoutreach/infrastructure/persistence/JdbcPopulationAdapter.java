package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.admin.PopulationPort;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPopulationAdapter implements PopulationPort {

    private static final String CONVERTED = """
            SELECT DISTINCT a.client_id, c.product
            FROM contact_attempt a JOIN campaign c ON c.campaign_id = a.campaign_id
            JOIN client_profile_snapshot s ON s.client_id = a.client_id
            WHERE s.legal_entity_id = :entity AND c.legal_entity_id = :entity AND a.outcome = 'CONVERTED' AND c.product IS NOT NULL
            """;
    private static final String STATUS_COUNTS = """
            SELECT m.status, COUNT(*) AS n FROM campaign_membership m
            JOIN campaign c ON c.campaign_id = m.campaign_id JOIN client_profile_snapshot s ON s.client_id = m.client_id
            WHERE c.legal_entity_id = :entity AND s.legal_entity_id = :entity AND m.campaign_id = :campaignId GROUP BY m.status
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    JdbcPopulationAdapter(NamedParameterJdbcTemplate jdbc, com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.jdbc = jdbc; this.entity = entity;
    }

    @Override
    public Map<UUID, Set<Product>> convertedProducts() {
        Map<UUID, Set<Product>> converted = new HashMap<>();
        jdbc.query(CONVERTED, new MapSqlParameterSource("entity", entity.entity()), rs -> {
            converted.computeIfAbsent(rs.getObject("client_id", UUID.class), id -> EnumSet.noneOf(Product.class))
                    .add(Product.valueOf(rs.getString("product")));
        });
        return converted;
    }

    @Override
    public Map<MembershipStatus, Integer> statusCounts(UUID campaignId) {
        Map<MembershipStatus, Integer> counts = new EnumMap<>(MembershipStatus.class);
        jdbc.query(STATUS_COUNTS, new MapSqlParameterSource("campaignId", campaignId).addValue("entity", entity.entity()),
                rs -> {
                    counts.put(MembershipStatus.valueOf(rs.getString("status")), rs.getInt("n"));
                });
        return counts;
    }
}
