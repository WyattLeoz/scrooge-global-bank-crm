package com.scrooge.crm.engagementoutreach.domain.membership;

import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignCatalog;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembershipRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaEvaluator;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaSpec;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.PriorityScore;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.PriorityScorer;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader.ClientContext;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientHistoryPort.HistoryAttempt;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.CampaignFacts;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.rules.MembershipDecision;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps {@code campaign_membership} current (spec §8.4, §8.5): for each (client, running
 * campaign) it evaluates criteria, then the contact rules, then the priority score, and stores
 * the answer. Every list reads this table; nothing is evaluated at read time.
 *
 * <p>Only running campaigns (ACTIVE, and today within their dates) are evaluated. Rows of
 * paused or ended campaigns are left as they were, for statistics.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class MembershipService {

    /** Statuses that are not ranked, so not scored. */
    private static final Set<MembershipStatus> UNSCORED = EnumSet.of(MembershipStatus.SUPPRESSED,
            MembershipStatus.INELIGIBLE);

    private final CampaignRepository campaigns;
    private final CampaignCatalog catalog;
    private final CampaignMembershipRepository memberships;
    private final ClientProfileSnapshotRepository snapshots;
    private final EngagementService engagementService;
    private final ClientContextLoader contexts;
    private final ContactRules rules;
    private final PriorityScorer scorer;
    private final ScoringSettings weights;
    private final BusinessCalendar calendar;

    public MembershipService(CampaignRepository campaigns, CampaignCatalog catalog, CampaignMembershipRepository memberships,
            ClientProfileSnapshotRepository snapshots, EngagementService engagementService,
            ClientContextLoader contexts, ContactRules rules,
            PriorityScorer scorer, ScoringSettings weights, BusinessCalendar calendar) {
        this.campaigns = campaigns;
        this.catalog = catalog;
        this.memberships = memberships;
        this.snapshots = snapshots;
        this.engagementService = engagementService;
        this.contexts = contexts;
        this.rules = rules;
        this.scorer = scorer;
        this.weights = weights;
        this.calendar = calendar;
    }

    /** One client against every running campaign. Run after anything about the client changes. */
    @Transactional
    public List<MembershipChange> recomputeForClient(UUID clientId, Instant now) {
        List<RunningCampaign> running = running(now);
        if (running.isEmpty()) {
            return List.of();
        }
        ClientContext client = contexts.load(clientId, now);
        Map<CampaignMembership.Id, CampaignMembership> existing = memberships.findByIdClientId(clientId).stream()
                .collect(Collectors.toMap(CampaignMembership::getId, Function.identity()));
        List<MembershipChange> changes = new ArrayList<>();
        for (RunningCampaign campaign : running) {
            CampaignMembership.Id id = new CampaignMembership.Id(campaign.campaign().getCampaignId(), clientId);
            MembershipChange change = evaluate(client, campaign, existing.get(id), now);
            if (change.from() != change.to()) {
                changes.add(change);
            }
        }
        return changes;
    }

    /**
     * One campaign against every client, after it is activated or its criteria change.
     *
     * @return how many clients were evaluated; 0 if the campaign is not running
     */
    @Transactional
    public int recomputeForCampaign(UUID campaignId, Instant now) {
        RunningCampaign campaign = running(now).stream()
                .filter(c -> c.campaign().getCampaignId().equals(campaignId))
                .findFirst().orElse(null);
        if (campaign == null) {
            return 0;
        }
        int evaluated = 0;
        for (ClientProfileSnapshot snapshot : snapshots.findAll(Sort.by("clientId"))) {
            UUID clientId = snapshot.getClientId();
            CampaignMembership existing = memberships.findById(new CampaignMembership.Id(campaignId, clientId))
                    .orElse(null);
            evaluate(contexts.load(clientId, now), campaign, existing, now);
            evaluated++;
        }
        return evaluated;
    }

    /**
     * The priority this client had in this campaign at {@code at}, from only what had happened
     * before it. Fills {@code priority_*_at_contact} for seeded history; the write path copies the
     * stored membership instead.
     */
    public PriorityScore scoreAt(UUID clientId, UUID campaignId, Instant at) {
        ClientProfileSnapshot snapshot = snapshots.findById(clientId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown client " + clientId));
        Campaign campaign = campaigns.findById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown campaign " + campaignId));
        EngagementResult engagement = engagementService.deriveAsOf(clientId, at);
        List<HistoryAttempt> attempts = contexts.attemptsBefore(clientId, at);
        ClientAttributes attributes = ClientAttributes.of(snapshot, engagement,
                ClientContextLoader.convertedProducts(attempts), calendar, at);
        return scorer.score(scoringInput(snapshot, attributes, attempts, RunningCampaign.of(campaign), at));
    }

    // --- evaluation -----------------------------------------------------------------------

    private MembershipChange evaluate(ClientContext client, RunningCampaign running, CampaignMembership existing,
            Instant now) {
        Campaign campaign = running.campaign();
        UUID campaignId = campaign.getCampaignId();
        List<HistoryAttempt> inCampaign = client.attempts().stream()
                .filter(attempt -> campaignId.equals(attempt.campaignId()))
                .toList();
        int outbound = (int) client.context().recentOutbound().stream().filter(a -> campaign.getCampaignId().equals(a.campaignId())).count();
        CampaignFacts facts = new CampaignFacts(campaignId, campaign.getAttemptCap(), outbound,
                inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.CONVERTED),
                inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.NOT_INTERESTED),
                CriteriaEvaluator.matches(running.criteria(), attributesFor(client, campaignId)));

        MembershipDecision decision = rules.membershipStatus(client.context(), facts, now);
        PriorityScore score = UNSCORED.contains(decision.status())
                ? null
                : scorer.score(scoringInput(client.snapshot(), client.attributes(), client.attempts(), running, now));

        CampaignMembership membership = existing;
        MembershipStatus before = null;
        if (membership == null) {
            membership = memberships.save(CampaignMembership.newFor(
                    new CampaignMembership.Id(campaignId, client.snapshot().getClientId()),
                    client.snapshot().getOwningAgentId(), now));
        } else {
            before = membership.getStatus();
        }
        membership.apply(decision.status(), decision.reason(), decision.availableFrom(),
                score == null ? null : score.score(), score == null ? null : score.tier(),
                score == null ? List.of() : score.reasons(), outbound, client.snapshot().getOwningAgentId(), now);
        return new MembershipChange(campaignId, campaign.getName(), before, decision.status());
    }

    /**
     * The client's attributes as this campaign's criteria should see them. A conversion made in
     * this campaign doesn't count: "has not converted to FD" means "before this campaign", so a
     * client who converts here shows as CONVERTED, not INELIGIBLE.
     */
    private static ClientAttributes attributesFor(ClientContext client, UUID campaignId) {
        boolean convertedHere = client.attempts().stream()
                .anyMatch(a -> campaignId.equals(a.campaignId()) && a.outcome() == Outcome.CONVERTED);
        if (!convertedHere) {
            return client.attributes();
        }
        return client.attributes().withConvertedProducts(ClientContextLoader.convertedProducts(
                client.attempts().stream().filter(a -> !campaignId.equals(a.campaignId())).toList()));
    }

    private ScoringInput scoringInput(ClientProfileSnapshot snapshot, ClientAttributes attributes,
            List<HistoryAttempt> attempts, RunningCampaign running, Instant now) {
        Campaign campaign = running.campaign();
        return new ScoringInput(
                new ScoringInput.Campaign(campaign.getCampaignId(), campaign.getKind(), campaign.getProduct(),
                        running.productFit()),
                attributes, snapshot.getTotalInitialDeposit(),
                attempts.stream().map(a -> new ScoringInput.PastAttempt(a.campaignId(), a.campaignName(),
                        a.direction(), a.channel(), a.outcome(), a.occurredAt())).toList(),
                now, weights, calendar);
    }

    /** ACTIVE campaigns whose dates include today (SGT), from the campaign cache. */
    private List<RunningCampaign> running(Instant now) {
        LocalDate today = calendar.dateOf(now);
        return catalog.active().stream()
                .filter(p -> !p.campaign().getStartDate().isAfter(today)
                        && (p.campaign().getEndDate() == null || !p.campaign().getEndDate().isBefore(today)))
                .map(p -> new RunningCampaign(p.campaign(), p.criteria(), p.productFit()))
                .toList();
    }

    /** A campaign with its criteria and product fit parsed once per recompute. */
    private record RunningCampaign(Campaign campaign, CriteriaSpec criteria, List<ProductFitRule> productFit) {

        static RunningCampaign of(Campaign campaign) {
            return new RunningCampaign(campaign, CriteriaParser.parse(campaign.getCriteria()),
                    CriteriaParser.parseProductFit(campaign.getProductFit()));
        }
    }
}
