package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.Condition;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaEvaluator;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaException;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaSpec;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.PriorityScorer;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader.ClientContext;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * A dry run of campaign criteria over today's clients (spec §10 {@code POST /campaigns/preview},
 * FR-7). Counts only: no client id or name is ever returned, so admins still see no client lists.
 * CLOSED and UNREACHABLE clients are left out, as they can never be listed.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class CampaignPreviewService {

    private static final Set<EngagementState> NEVER_LISTED = EnumSet.of(EngagementState.CLOSED,
            EngagementState.UNREACHABLE);

    private final ClientProfileSnapshotRepository snapshots;
    private final ClientEngagementRepository engagements;
    private final PopulationPort population;
    private final ClientContextLoader contexts;
    private final PriorityScorer scorer;
    private final ScoringSettings weights;
    private final BusinessCalendar calendar;

    public CampaignPreviewService(ClientProfileSnapshotRepository snapshots, ClientEngagementRepository engagements,
            PopulationPort population, ClientContextLoader contexts, PriorityScorer scorer, ScoringSettings weights,
            BusinessCalendar calendar) {
        this.snapshots = snapshots;
        this.engagements = engagements;
        this.population = population;
        this.contexts = contexts;
        this.scorer = scorer;
        this.weights = weights;
        this.calendar = calendar;
    }

    /**
     * @param evaluated clients considered (everyone not CLOSED or UNREACHABLE)
     * @param byAgent matching clients per owning agent id
     * @param byTier matching clients by the tier they would score at in this campaign
     * @param topExcludingCondition the condition that removed the most clients; null if none did
     */
    public record Preview(int evaluated, int matching, Map<EngagementState, Integer> byState,
            Map<String, Integer> byAgent, Map<PriorityTier, Integer> byTier, Excluding topExcludingCondition) {
    }

    /** {@code index} is the condition's position in {@code criteria.all}. */
    public record Excluding(int index, String condition, int excluded) {
    }

    @Transactional(readOnly = true)
    public Preview preview(CampaignKind kind, Product product, JsonNode criteria, JsonNode productFit) {
        CriteriaSpec spec;
        List<ProductFitRule> fit;
        try {
            spec = CriteriaParser.parse(criteria);
        } catch (CriteriaException e) {
            throw new CriteriaException("/criteria" + e.pointer(), e.getMessage());
        }
        try {
            fit = productFit == null ? List.of() : CriteriaParser.parseProductFit(productFit);
        } catch (CriteriaException e) {
            throw new CriteriaException("/productFit" + e.pointer(), e.getMessage());
        }

        Instant now = calendar.now();
        Map<UUID, ClientEngagement> engagementById = engagements.findAll().stream()
                .collect(Collectors.toMap(ClientEngagement::getClientId, Function.identity()));
        var converted = population.convertedProducts();
        Map<EngagementState, Integer> byState = new EnumMap<>(EngagementState.class);
        Map<String, Integer> byAgent = new TreeMap<>();
        Map<PriorityTier, Integer> byTier = new EnumMap<>(PriorityTier.class);
        Map<Integer, Integer> excludedBy = new TreeMap<>();
        int evaluated = 0;
        int matching = 0;
        ScoringInput.Campaign hypothetical = new ScoringInput.Campaign(UUID.randomUUID(), kind, product, fit);

        for (ClientProfileSnapshot client : snapshots.findAll()) {
            ClientEngagement engagement = engagementById.get(client.getClientId());
            if (engagement == null || NEVER_LISTED.contains(engagement.getState())) {
                continue;
            }
            evaluated++;
            ClientAttributes attributes = ClientAttributes.of(client, engagement.asResult(),
                    converted.getOrDefault(client.getClientId(), Set.of()), calendar, now);
            var failing = CriteriaEvaluator.firstFailingCondition(spec, attributes);
            if (failing.isPresent()) {
                excludedBy.merge(spec.conditions().indexOf(failing.get()), 1, Integer::sum);
                continue;
            }
            matching++;
            byState.merge(engagement.getState(), 1, Integer::sum);
            byAgent.merge(client.getOwningAgentId(), 1, Integer::sum);
            byTier.merge(tier(client, hypothetical, now), 1, Integer::sum);
        }

        Excluding top = excludedBy.entrySet().stream()
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(e -> -e.getKey()))
                .map(e -> {
                    Condition condition = spec.conditions().get(e.getKey());
                    return new Excluding(e.getKey(), condition.describe(), e.getValue());
                })
                .orElse(null);
        return new Preview(evaluated, matching, byState, byAgent, byTier, top);
    }

    /** The tier this client would score at in the previewed campaign, from their real history. */
    private PriorityTier tier(ClientProfileSnapshot client, ScoringInput.Campaign campaign, Instant now) {
        ClientContext context = contexts.load(client.getClientId(), now);
        ScoringInput input = new ScoringInput(campaign, context.attributes(), client.getTotalInitialDeposit(),
                context.attempts().stream().map(a -> new ScoringInput.PastAttempt(a.campaignId(), a.campaignName(),
                        a.direction(), a.channel(), a.outcome(), a.occurredAt())).toList(),
                now, weights, calendar);
        return scorer.score(input).tier();
    }
}
