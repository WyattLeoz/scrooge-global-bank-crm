package com.scrooge.crm.engagementoutreach.domain.queue;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.queue.AgentCountsPort.CampaignCounts;
import com.scrooge.crm.engagementoutreach.domain.queue.AgentCountsPort.Totals;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Campaigns as an agent sees them: the list, one campaign's detail, and the home summary. */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class CampaignOverviewService {

    private final CampaignRepository campaigns;
    private final AgentCountsPort counts;
    private final QueueService queues;
    private final BusinessCalendar calendar;

    public CampaignOverviewService(CampaignRepository campaigns, AgentCountsPort counts, QueueService queues,
            BusinessCalendar calendar) {
        this.campaigns = campaigns;
        this.counts = counts;
        this.queues = queues;
        this.calendar = calendar;
    }

    /** A campaign with the agent's own counts. */
    public record CampaignWithCounts(Campaign campaign, CampaignCounts counts) {
    }

    /**
     * One campaign in full. {@code criteria} are the conditions as readable lines, and
     * {@code productFit} the labels of the rules that add points.
     */
    public record CampaignDetail(Campaign campaign, CampaignCounts counts, List<String> criteria,
            List<String> productFit) {
    }

    /** The agent's home: one card per ACTIVE campaign, plus totals (spec §10 {@code /me/summary}). */
    public record AgentSummary(List<CampaignWithCounts> campaigns, Totals totals) {
    }

    /** ACTIVE campaigns, plus ENDED ones when asked; never drafts or paused ones. */
    @Transactional(readOnly = true)
    public List<CampaignWithCounts> campaigns(String agentId, boolean includeEnded) {
        Set<CampaignStatus> shown = includeEnded
                ? EnumSet.of(CampaignStatus.ACTIVE, CampaignStatus.ENDED)
                : EnumSet.of(CampaignStatus.ACTIVE);
        Map<UUID, CampaignCounts> byCampaign = perCampaign(agentId);
        return campaigns.findAll().stream()
                .filter(c -> shown.contains(c.getStatus()))
                .sorted(ORDER)
                .map(c -> new CampaignWithCounts(c, byCampaign.getOrDefault(c.getCampaignId(), CampaignCounts.NONE)))
                .toList();
    }

    @Transactional(readOnly = true)
    public CampaignDetail campaign(String agentId, UUID campaignId) {
        Campaign campaign = queues.visibleCampaign(campaignId);
        return new CampaignDetail(campaign,
                perCampaign(agentId).getOrDefault(campaignId, CampaignCounts.NONE),
                CriteriaParser.parse(campaign.getCriteria()).describe(),
                CriteriaParser.parseProductFit(campaign.getProductFit()).stream().map(ProductFitRule::label).toList());
    }

    @Transactional(readOnly = true)
    public AgentSummary summary(String agentId) {
        Instant now = calendar.now();
        return new AgentSummary(campaigns(agentId, false), counts.totals(agentId, endOfToday(now), weekStart(now)));
    }

    private Map<UUID, CampaignCounts> perCampaign(String agentId) {
        Instant now = calendar.now();
        return counts.perCampaign(agentId, endOfToday(now), weekStart(now));
    }

    private Instant endOfToday(Instant now) {
        return calendar.startOf(calendar.dateOf(now).plusDays(1));
    }

    /** Monday 00:00 SGT of the current week. */
    private Instant weekStart(Instant now) {
        LocalDate monday = calendar.dateOf(now).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return calendar.startOf(monday);
    }

    /** SALES before LIFECYCLE, then the campaign ending soonest, then name. */
    private static final Comparator<Campaign> ORDER = Comparator
            .comparing((Campaign c) -> c.getKind().name(), Comparator.reverseOrder())
            .thenComparing(c -> c.getEndDate() == null ? LocalDate.MAX : c.getEndDate())
            .thenComparing(Campaign::getName);
}
