package com.scrooge.crm.engagementoutreach.domain.queue;

import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembershipRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.client.AgeBand;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppression;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppressionRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.membership.ActionKind;
import com.scrooge.crm.engagementoutreach.domain.membership.NextActionPicker;
import com.scrooge.crm.engagementoutreach.domain.membership.NextActionPicker.Candidate;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The agent's lists (spec §8.4): the Today queue, which shows each client once, and the ranked
 * list per campaign. Everything is read from the membership read model; nothing is evaluated
 * here. CLOSED and UNREACHABLE clients never appear.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class QueueService {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 100;

    private static final Set<EngagementState> NEVER_LISTED = EnumSet.of(EngagementState.CLOSED,
            EngagementState.UNREACHABLE);
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private final CampaignRepository campaigns;
    private final CampaignMembershipRepository memberships;
    private final ClientProfileSnapshotRepository snapshots;
    private final ClientEngagementRepository engagements;
    private final ScheduledCallbackRepository callbacks;
    private final ChannelSuppressionRepository suppressions;
    private final BusinessCalendar calendar;

    public QueueService(CampaignRepository campaigns, CampaignMembershipRepository memberships,
            ClientProfileSnapshotRepository snapshots, ClientEngagementRepository engagements,
            ScheduledCallbackRepository callbacks, ChannelSuppressionRepository suppressions,
            BusinessCalendar calendar) {
        this.campaigns = campaigns;
        this.memberships = memberships;
        this.snapshots = snapshots;
        this.engagements = engagements;
        this.callbacks = callbacks;
        this.suppressions = suppressions;
        this.calendar = calendar;
    }

    /**
     * The Today queue (spec §8.4): callbacks due by the end of today (overdue first), then one
     * row per client with at least one ELIGIBLE membership, best campaign first by
     * {@link NextActionPicker#BEST_FIRST}, ranked by score and then the client contacted longest ago.
     *
     * @param kind only items of this kind; null for all
     */
    @Transactional(readOnly = true)
    public List<QueueItem> today(String agentId, ActionKind kind, int limit) {
        Instant now = calendar.now();
        Instant endOfToday = calendar.startOf(calendar.dateOf(now).plusDays(1));
        Clients clients = loadOwned(agentId, now);
        Map<UUID, Campaign> campaignsById = allCampaigns();

        Map<UUID, List<Candidate>> eligible = new HashMap<>();
        for (CampaignMembership m : memberships.findListable(agentId, MembershipStatus.ELIGIBLE)) {
            Campaign campaign = campaignsById.get(m.getId().campaignId());
            if (campaign != null && clients.ids().contains(m.getId().clientId()) && campaign.getStatus() == CampaignStatus.ACTIVE) {
                eligible.computeIfAbsent(m.getId().clientId(), id -> new ArrayList<>()).add(new Candidate(campaign, m));
            }
        }
        eligible.values().forEach(list -> list.sort(NextActionPicker.BEST_FIRST));

        List<Ranked> ranked = new ArrayList<>();
        Set<UUID> listed = new HashSet<>();
        for (ScheduledCallback callback : callbacks.findByStatusAndClientIdIn(CallbackStatus.OPEN, clients.ids())) {
            UUID clientId = callback.getClientId();
            if (callback.getDueAt().isBefore(endOfToday) && clients.listable(clientId)) {
                boolean overdue = callback.getDueAt().isBefore(now);
                ranked.add(new Ranked(overdue ? 0 : 1, callback.getDueAt(), 0, null, clientId,
                        callbackItem(callback, overdue, clients, campaignsById, eligible.getOrDefault(clientId, List.of()))));
                listed.add(clientId);
            }
        }
        eligible.forEach((clientId, candidates) -> {
            if (listed.contains(clientId) || !clients.listable(clientId)) {
                return;
            }
            Candidate best = candidates.getFirst();
            ClientEngagement engagement = clients.engagement(clientId);
            ranked.add(new Ranked(2, null, score(best.membership()), engagement.getLastAttemptAt(), clientId,
                    membershipItem(best, candidates.subList(1, candidates.size()), clients)));
        });

        return ranked.stream()
                .sorted(Ranked.ORDER)
                .map(Ranked::item)
                .filter(item -> kind == null || item.kind() == kind)
                .limit(limit)
                .toList();
    }

    /**
     * One campaign's list for the agent, ranked (spec §20.4). Any membership status can be
     * listed; LIMITED shows who becomes callable and when.
     */
    @Transactional(readOnly = true)
    public Page<QueueItem> campaignQueue(String agentId, UUID campaignId, MembershipStatus status, PriorityTier tier,
            Pageable pageable) {
        Campaign campaign = visibleCampaign(campaignId);
        Page<CampaignMembership> page = memberships.campaignQueue(agentId, campaignId, status, tier, pageable);
        Set<UUID> clientIds = page.getContent().stream().map(m -> m.getId().clientId()).collect(Collectors.toSet());
        Clients clients = load(snapshots.findAllById(clientIds), calendar.now());
        Map<UUID, Campaign> campaignsById = allCampaigns();
        Map<UUID, List<Candidate>> others = new HashMap<>();
        for (CampaignMembership m : memberships.findByIdClientIdInAndStatus(clientIds, MembershipStatus.ELIGIBLE)) {
            Campaign other = campaignsById.get(m.getId().campaignId());
            if (other != null && !other.getCampaignId().equals(campaignId) && other.getStatus() == CampaignStatus.ACTIVE) {
                others.computeIfAbsent(m.getId().clientId(), id -> new ArrayList<>()).add(new Candidate(other, m));
            }
        }
        others.values().forEach(list -> list.sort(NextActionPicker.BEST_FIRST));
        return page.map(m -> membershipItem(new Candidate(campaign, m),
                others.getOrDefault(m.getId().clientId(), List.of()), clients));
    }

    /** A campaign agents may see: anything but a draft. */
    Campaign visibleCampaign(UUID campaignId) {
        return campaigns.findById(campaignId)
                .filter(c -> c.getStatus() != CampaignStatus.DRAFT)
                .orElseThrow(() -> new CampaignNotFoundException(campaignId));
    }

    // --- item building ------------------------------------------------------------------------

    private QueueItem membershipItem(Candidate candidate, List<Candidate> alsoEligible, Clients clients) {
        CampaignMembership m = candidate.membership();
        Campaign campaign = candidate.campaign();
        UUID clientId = m.getId().clientId();
        ClientEngagement engagement = clients.engagement(clientId);
        return new QueueItem(
                "m-" + campaign.getCampaignId() + "-" + clientId,
                NextActionPicker.kind(candidate, engagement.getState()),
                clients.ref(clientId),
                new QueueItem.CampaignRef(campaign.getCampaignId(), campaign.getName(), campaign.getKind()),
                NextActionPicker.why(candidate),
                priority(m),
                m.getStatus(),
                m.getOutboundAttempts(),
                campaign.getAttemptCap(),
                null,
                false,
                m.getAvailableFrom(),
                clients.allowedChannels(clientId),
                also(alsoEligible),
                engagement.getLastAttemptAt());
    }

    private QueueItem callbackItem(ScheduledCallback callback, boolean overdue, Clients clients,
            Map<UUID, Campaign> campaignsById, List<Candidate> eligible) {
        UUID clientId = callback.getClientId();
        Campaign campaign = callback.getCampaignId() == null ? null : campaignsById.get(callback.getCampaignId());
        CampaignMembership membership = campaign == null ? null : memberships
                .findById(new CampaignMembership.Id(campaign.getCampaignId(), clientId)).orElse(null);
        String why = overdue
                ? "Callback overdue since " + DAY_TIME.format(callback.getDueAt().atZone(calendar.zone()))
                : "Callback due today at " + TIME.format(callback.getDueAt().atZone(calendar.zone()));
        return new QueueItem(
                "cb-" + callback.getCallbackId(),
                ActionKind.CALLBACK,
                clients.ref(clientId),
                campaign == null ? null : new QueueItem.CampaignRef(campaign.getCampaignId(), campaign.getName(),
                        campaign.getKind()),
                why,
                membership == null ? null : priority(membership),
                null,
                membership == null ? 0 : membership.getOutboundAttempts(),
                campaign == null ? 0 : campaign.getAttemptCap(),
                callback.getDueAt(),
                overdue,
                null,
                clients.allowedChannels(clientId),
                also(eligible),
                clients.engagement(clientId).getLastAttemptAt());
    }

    private static QueueItem.Priority priority(CampaignMembership m) {
        return m.getPriorityScore() == null
                ? null
                : new QueueItem.Priority(m.getPriorityScore(), m.getPriorityTier(), m.getReasons());
    }

    private static List<QueueItem.AlsoEligible> also(List<Candidate> candidates) {
        return candidates.stream().map(c -> new QueueItem.AlsoEligible(c.campaign().getCampaignId(),
                c.campaign().getName(), c.membership().getPriorityScore())).toList();
    }

    private static int score(CampaignMembership m) {
        return m.getPriorityScore() == null ? 0 : m.getPriorityScore();
    }

    private Map<UUID, Campaign> allCampaigns() {
        return campaigns.findAll().stream().collect(Collectors.toMap(Campaign::getCampaignId, Function.identity()));
    }

    // --- the agent's clients, loaded once per request --------------------------------------------

    private Clients loadOwned(String agentId, Instant now) {
        return load(snapshots.findByOwningAgentId(agentId), now);
    }

    private Clients load(Collection<ClientProfileSnapshot> owned, Instant now) {
        Map<UUID, ClientProfileSnapshot> byId = owned.stream()
                .collect(Collectors.toMap(ClientProfileSnapshot::getClientId, Function.identity()));
        Map<UUID, ClientEngagement> engagement = engagements.findAllById(byId.keySet()).stream()
                .collect(Collectors.toMap(ClientEngagement::getClientId, Function.identity()));
        Map<UUID, Set<Channel>> suppressed = new HashMap<>();
        for (ChannelSuppression s : suppressions.findByIdClientIdIn(byId.keySet())) {
            if (!s.getCreatedAt().isAfter(now) && (s.getExpiresAt() == null || s.getExpiresAt().isAfter(now))) {
                suppressed.computeIfAbsent(s.getId().clientId(), id -> EnumSet.noneOf(Channel.class))
                        .add(s.getId().channel());
            }
        }
        return new Clients(byId, engagement, suppressed, calendar.dateOf(now));
    }

    private record Clients(Map<UUID, ClientProfileSnapshot> snapshots, Map<UUID, ClientEngagement> engagements,
            Map<UUID, Set<Channel>> suppressed, LocalDate today) {

        Set<UUID> ids() {
            return snapshots.keySet();
        }

        ClientEngagement engagement(UUID clientId) {
            return engagements.get(clientId);
        }

        boolean listable(UUID clientId) {
            ClientEngagement engagement = engagements.get(clientId);
            return engagement != null && !NEVER_LISTED.contains(engagement.getState());
        }

        List<Channel> allowedChannels(UUID clientId) {
            Set<Channel> blocked = suppressed.getOrDefault(clientId, Set.of());
            return EnumSet.allOf(Channel.class).stream().filter(c -> !blocked.contains(c)).toList();
        }

        QueueItem.ClientRef ref(UUID clientId) {
            ClientProfileSnapshot s = snapshots.get(clientId);
            return new QueueItem.ClientRef(clientId, s.getDisplayName(),
                    AgeBand.of(AgeBand.age(s.getDateOfBirth(), today)), engagements.get(clientId).getState(),
                    DepositBand.fromAmount(s.getTotalInitialDeposit()));
        }
    }

    /**
     * Rank key (spec §8.4): group 0 overdue callbacks and 1 callbacks due today, both by due
     * time; group 2 memberships, by score descending, then the client contacted longest ago
     * (never contacted first), then client id.
     */
    private record Ranked(int group, Instant dueAt, int score, Instant lastAttemptAt, UUID clientId,
            QueueItem item) {

        static final Comparator<Ranked> ORDER = Comparator.comparingInt(Ranked::group)
                .thenComparing(Ranked::dueAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Ranked::score, Comparator.reverseOrder())
                .thenComparing(Ranked::lastAttemptAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Ranked::clientId);
    }
}
