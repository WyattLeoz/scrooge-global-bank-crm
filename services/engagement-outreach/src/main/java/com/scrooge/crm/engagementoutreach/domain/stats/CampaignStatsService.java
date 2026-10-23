package com.scrooge.crm.engagementoutreach.domain.stats;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.client.AgeBand;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStats.Group;
import com.scrooge.crm.engagementoutreach.domain.stats.StatsPort.ClientOutcome;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Honest campaign metrics (spec §14). Conversion by the tier a client had at their first attempt
 * is how the priority score is judged; it replaces a gains chart. The seed's outcomes never saw
 * the score (spec §13.6), so whatever split appears is a real result, weak or strong.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class CampaignStatsService {

    /** Incremented by the write path on every 422 CLOSED refusal; tagged with the campaign. */
    public static final String BLOCKED_METRIC = "outreach.closed_contact_blocked";
    static final String UNSCORED = "UNSCORED";

    private final CampaignRepository campaigns;
    private final StatsPort stats;
    private final MeterRegistry meters;
    private final BusinessCalendar calendar;

    public CampaignStatsService(CampaignRepository campaigns, StatsPort stats, MeterRegistry meters,
            BusinessCalendar calendar) {
        this.campaigns = campaigns;
        this.stats = stats;
        this.meters = meters;
        this.calendar = calendar;
    }

    /**
     * @param agentId null for all agents (admins); an agent sees only their own attempts and clients,
     *     and only campaigns that are not drafts
     */
    @Transactional(readOnly = true)
    public CampaignStats stats(UUID campaignId, String agentId, Instant from, Instant to) {
        Campaign campaign = campaigns.findById(campaignId)
                .filter(c -> agentId == null || c.getStatus() != CampaignStatus.DRAFT)
                .orElseThrow(() -> new CampaignNotFoundException(campaignId));
        StatsPort.MembershipCounts members = stats.memberships(campaignId, agentId);
        List<ClientOutcome> clients = stats.clientOutcomes(campaignId, agentId, from, to).stream()
                .filter(ClientOutcome::contacted)
                .toList();

        long contacted = clients.size();
        long reached = clients.stream().filter(ClientOutcome::reached).count();
        long interested = clients.stream().filter(ClientOutcome::interested).count();
        List<ClientOutcome> converters = clients.stream().filter(ClientOutcome::converted).toList();
        long converted = converters.size();
        Double avgAttempts = converters.isEmpty() ? null
                : round(converters.stream().mapToInt(ClientOutcome::attemptsToConvert).average().orElseThrow());

        List<Group> byTier = group(clients, c -> c.firstTier() == null ? UNSCORED : c.firstTier());
        var today = calendar.dateOf(calendar.now());
        return new CampaignStats(
                agentId == null ? "ALL_AGENTS" : "OWN_ATTEMPTS",
                members.targeted(),
                members.eligibleNow(),
                contacted,
                reached,
                rate(reached, contacted),
                converted,
                rate(converted, contacted),
                avgAttempts,
                byTier,
                group(clients, ClientOutcome::firstAgent),
                group(clients, c -> c.firstChannel().name()),
                group(clients, c -> AgeBand.of(AgeBand.age(c.dateOfBirth(), today))),
                new CampaignStats.Limits(members.capped(), members.limited(), members.declined(), members.suppressed()),
                stats.ruleOverrides(campaignId, agentId, from, to),
                new CampaignStats.Compliance(blocked(campaign), stats.outboundAfterClosure(campaignId)),
                new CampaignStats.Funnel(members.targeted(), contacted, reached, interested, converted),
                headline(byTier));
    }

    /** The compliance KPI across every campaign and non-campaign contact. */
    @Transactional(readOnly = true)
    public long outboundAfterClosure() {
        return stats.outboundAfterClosure(null);
    }

    private static List<Group> group(List<ClientOutcome> clients, Function<ClientOutcome, String> key) {
        Map<String, long[]> counts = new TreeMap<>();
        for (ClientOutcome client : clients) {
            long[] c = counts.computeIfAbsent(key.apply(client), k -> new long[2]);
            c[0]++;
            if (client.converted()) {
                c[1]++;
            }
        }
        return counts.entrySet().stream()
                .map(e -> new Group(e.getKey(), e.getValue()[0], e.getValue()[1], rate(e.getValue()[1], e.getValue()[0])))
                .toList();
    }

    /** From the data only. No ratio when a tier is missing or LOW converted nobody: never invented. */
    static CampaignStats.Headline headline(List<Group> byTier) {
        Double high = rateOf(byTier, "HIGH").orElse(null);
        Double low = rateOf(byTier, "LOW").orElse(null);
        if (high == null || low == null || low == 0) {
            return new CampaignStats.Headline(high, low, null, null);
        }
        double ratio = round(high / low);
        String text = String.format(Locale.ENGLISH, "HIGH-priority clients converted at %.1f%% vs %.1f%% for LOW (%.1f×)",
                high * 100, low * 100, ratio);
        return new CampaignStats.Headline(high, low, ratio, text);
    }

    private static Optional<Double> rateOf(List<Group> groups, String key) {
        return groups.stream().filter(g -> g.key().equals(key)).map(Group::conversionRate).findFirst();
    }

    private long blocked(Campaign campaign) {
        Counter counter = meters.find(BLOCKED_METRIC).tag("campaign", campaign.getCampaignId().toString()).counter();
        return counter == null ? 0 : (long) counter.count();
    }

    static Double rate(long part, long whole) {
        return whole == 0 ? null : round((double) part / whole);
    }

    private static double round(double value) {
        return Math.round(value * 10_000) / 10_000.0;
    }
}
