package com.scrooge.crm.engagementoutreach.domain.profile;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembershipRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.client.AgeBand;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppression;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppressionRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.client.SuppressionSource;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader.ClientContext;
import com.scrooge.crm.engagementoutreach.domain.membership.NextActionPicker;
import com.scrooge.crm.engagementoutreach.domain.membership.NextActionPicker.Candidate;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleCode;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds the client outreach profile from stored facts and the same rule inputs the membership engine uses. */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class ClientProfileService {

    /** Limits that lift on their own, so they have a "next allowed" time. */
    private static final Set<RuleCode> TEMPORARY = EnumSet.of(RuleCode.CALLBACK_PENDING, RuleCode.COOLDOWN,
            RuleCode.ROLLING_LIMIT, RuleCode.DAILY_LIMIT);

    private final ClientAccessService access;
    private final ClientContextLoader contexts;
    private final ClientEngagementRepository engagements;
    private final ClientClosureRepository closures;
    private final ChannelSuppressionRepository suppressions;
    private final ScheduledCallbackRepository callbacks;
    private final CampaignRepository campaigns;
    private final CampaignMembershipRepository memberships;
    private final ContactRules rules;
    private final RuleSettings settings;
    private final BusinessCalendar calendar;

    public ClientProfileService(ClientAccessService access, ClientContextLoader contexts,
            ClientEngagementRepository engagements, ClientClosureRepository closures,
            ChannelSuppressionRepository suppressions, ScheduledCallbackRepository callbacks,
            CampaignRepository campaigns, CampaignMembershipRepository memberships, ContactRules rules,
            RuleSettings settings, BusinessCalendar calendar) {
        this.access = access;
        this.contexts = contexts;
        this.engagements = engagements;
        this.closures = closures;
        this.suppressions = suppressions;
        this.callbacks = callbacks;
        this.campaigns = campaigns;
        this.memberships = memberships;
        this.rules = rules;
        this.settings = settings;
        this.calendar = calendar;
    }

    @Transactional(readOnly = true)
    public ClientProfile profile(String callerId, UUID clientId) {
        ClientProfileSnapshot snapshot = access.requireOwnedForRead(callerId, clientId);
        Instant now = calendar.now();
        ClientContext context = contexts.load(clientId, now);
        ClientEngagement engagement = engagements.findById(clientId)
                .orElseThrow(() -> new IllegalStateException("No engagement for client " + clientId));

        ClientProfile.Closure closure = closures.findByClientIdAndReopenedAtIsNull(clientId)
                .map(c -> new ClientProfile.Closure(c.getClosureId(), c.getReason(), c.getClosedAt()))
                .orElse(null);
        Map<UUID, Campaign> campaignsById = campaigns.findAll().stream()
                .collect(Collectors.toMap(Campaign::getCampaignId, Function.identity()));
        ClientProfile.OpenCallback callback = callbacks.findByClientIdAndStatus(clientId, CallbackStatus.OPEN)
                .map(cb -> openCallback(cb, campaignsById, now))
                .orElse(null);
        List<Candidate> standings = memberships.findByIdClientId(clientId).stream()
                .filter(m -> campaignsById.containsKey(m.getId().campaignId()))
                .map(m -> new Candidate(campaignsById.get(m.getId().campaignId()), m))
                .filter(c -> c.campaign().getStatus() == CampaignStatus.ACTIVE)
                .sorted(NextActionPicker.BEST_FIRST)
                .toList();

        LocalDate today = calendar.dateOf(now);
        return new ClientProfile(
                snapshot,
                context.attributes().ageYears(),
                AgeBand.of(context.attributes().ageYears()),
                context.attributes().tenureMonths(),
                DepositBand.fromAmount(snapshot.getTotalInitialDeposit()),
                engagement,
                settings.unreachableAfterFailures(),
                closure,
                channels(clientId, now),
                limits(context, now, today),
                callback,
                standings.stream().map(c -> new ClientProfile.CampaignStanding(c.campaign(), c.membership())).toList(),
                NextActionPicker.pick(callback == null ? null : callback.dueAt(),
                        callback == null ? null : callback.campaignId(), now, calendar.startOf(today.plusDays(1)),
                        engagement.getState(), standings).orElse(null));
    }

    private List<ClientProfile.ChannelStatus> channels(UUID clientId, Instant now) {
        Map<Channel, ChannelSuppression> active = suppressions.findByIdClientId(clientId).stream()
                .filter(s -> !s.getCreatedAt().isAfter(now) && (s.getExpiresAt() == null || s.getExpiresAt().isAfter(now)))
                .collect(Collectors.toMap(s -> s.getId().channel(), Function.identity(), (a, b) ->
                        a.getId().source() == SuppressionSource.DNC_REGISTRY ? a : b));
        return EnumSet.allOf(Channel.class).stream().map(channel -> Optional.ofNullable(active.get(channel))
                        .map(s -> new ClientProfile.ChannelStatus(channel, false, s.getId().source()
                                == SuppressionSource.DNC_REGISTRY
                                ? "On the DNC Registry"
                                : "Client asked not to be contacted by " + channel.label().toLowerCase()))
                        .orElse(new ClientProfile.ChannelStatus(channel, true, null)))
                .toList();
    }

    /**
     * The same rule check the write path runs for a non-campaign outbound contact now. BRANCH is
     * used as the channel so per-channel suppression (shown separately) doesn't count here.
     */
    private ClientProfile.Limits limits(ClientContext context, Instant now, LocalDate today) {
        Instant windowStart = now.minus(Duration.ofDays(settings.rollingWindowDays()));
        List<Instant> outbound = context.attempts().stream()
                .filter(a -> a.direction() == Direction.OUTBOUND)
                .map(a -> a.occurredAt())
                .toList();
        List<RuleViolation> violations = rules.checkLog(context.context(), null, Channel.BRANCH, Direction.OUTBOUND,
                now, now);
        boolean blockedForGood = violations.stream().anyMatch(v -> !TEMPORARY.contains(v.code()));
        Instant nextAllowedAt = blockedForGood ? null : violations.stream()
                .map(RuleViolation::availableFrom)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        return new ClientProfile.Limits(
                (int) outbound.stream().filter(at -> at.isAfter(windowStart)).count(),
                settings.rollingLimit(),
                settings.rollingWindowDays(),
                outbound.stream().anyMatch(at -> calendar.dateOf(at).equals(today)),
                nextAllowedAt);
    }

    private static ClientProfile.OpenCallback openCallback(ScheduledCallback callback, Map<UUID, Campaign> campaigns,
            Instant now) {
        Campaign campaign = callback.getCampaignId() == null ? null : campaigns.get(callback.getCampaignId());
        return new ClientProfile.OpenCallback(callback.getCallbackId(), callback.getDueAt(),
                callback.getDueAt().isBefore(now), callback.getCampaignId(), campaign == null ? null : campaign.getName());
    }
}
