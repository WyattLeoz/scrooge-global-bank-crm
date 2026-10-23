package com.scrooge.crm.engagementoutreach.domain.campaign;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CampaignMembershipRepository extends JpaRepository<CampaignMembership, CampaignMembership.Id> {

    @Query("select m from CampaignMembership m, Campaign c, ClientProfileSnapshot s where c.campaignId = m.id.campaignId and s.clientId = m.id.clientId and c.legalEntityId = :#{@outreachEntity.entity()} and s.legalEntityId = :#{@outreachEntity.entity()} and m.id.clientId = :clientId")
    List<CampaignMembership> findByIdClientId(UUID clientId);

    @Query("select m from CampaignMembership m, Campaign c, ClientProfileSnapshot s where c.campaignId = m.id.campaignId and s.clientId = m.id.clientId and c.legalEntityId = :#{@outreachEntity.entity()} and s.legalEntityId = :#{@outreachEntity.entity()} and m.id.clientId in :clientIds and m.status = :status")
    List<CampaignMembership> findByIdClientIdInAndStatus(Collection<UUID> clientIds, MembershipStatus status);

    /**
     * An agent's memberships with one status, leaving out clients who are CLOSED or UNREACHABLE:
     * they never appear in any list (spec §13.3, QA-S3).
     */
    @Query("""
            select m from CampaignMembership m, ClientEngagement e, Campaign c, ClientProfileSnapshot s
            where c.campaignId = m.id.campaignId and s.clientId = m.id.clientId
              and c.legalEntityId = :#{@outreachEntity.entity()} and s.legalEntityId = :#{@outreachEntity.entity()}
              and e.clientId = m.id.clientId and s.owningAgentId = :agentId and m.owningAgentId = :agentId and m.status = :status
              and e.state not in (com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.CLOSED,
                                  com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.UNREACHABLE)
            """)
    List<CampaignMembership> findListable(@Param("agentId") String agentId, @Param("status") MembershipStatus status);

    /**
     * One page of a campaign list (spec §20.4, ix_membership_queue): highest score first, then
     * the client contacted longest ago, then client id for a stable order. CLOSED and
     * UNREACHABLE clients are never listed, whatever the status filter.
     */
    @Query(value = """
            select m from CampaignMembership m, ClientEngagement e, Campaign c, ClientProfileSnapshot s
            where c.campaignId = m.id.campaignId and s.clientId = m.id.clientId
              and c.legalEntityId = :#{@outreachEntity.entity()} and s.legalEntityId = :#{@outreachEntity.entity()}
              and e.clientId = m.id.clientId and s.owningAgentId = :agentId and m.owningAgentId = :agentId and m.id.campaignId = :campaignId
              and m.status = :status and (:tier is null or m.priorityTier = :tier)
              and e.state not in (com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.CLOSED,
                                  com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.UNREACHABLE)
            order by m.priorityScore desc nulls last, e.lastAttemptAt asc nulls first, m.id.clientId
            """, countQuery = """
            select count(m) from CampaignMembership m, ClientEngagement e, Campaign c, ClientProfileSnapshot s
            where c.campaignId = m.id.campaignId and s.clientId = m.id.clientId
              and c.legalEntityId = :#{@outreachEntity.entity()} and s.legalEntityId = :#{@outreachEntity.entity()}
              and e.clientId = m.id.clientId and s.owningAgentId = :agentId and m.owningAgentId = :agentId and m.id.campaignId = :campaignId
              and m.status = :status and (:tier is null or m.priorityTier = :tier)
              and e.state not in (com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.CLOSED,
                                  com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState.UNREACHABLE)
            """)
    Page<CampaignMembership> campaignQueue(@Param("agentId") String agentId, @Param("campaignId") UUID campaignId,
            @Param("status") MembershipStatus status, @Param("tier") PriorityTier tier, Pageable page);
}
