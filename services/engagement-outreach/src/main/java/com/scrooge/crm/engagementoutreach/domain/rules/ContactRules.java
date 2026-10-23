package com.scrooge.crm.engagementoutreach.domain.rules;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.CampaignFacts;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The contact rules of spec §7 and §9, as one pure class used by both the eligibility engine
 * ({@link #membershipStatus}) and the write path ({@link #checkLog}). Each rule is written once,
 * so "why isn't this client in my list?" and "why was my log refused?" always agree.
 *
 * <p>Rules restrict OUTBOUND contact only and are always judged at {@code now}, never replayed
 * at a past moment (ADR 0005).
 */
public final class ContactRules {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);
    private static final Set<Channel> REMOTE_CHANNELS = EnumSet.of(Channel.PHONE, Channel.SMS, Channel.EMAIL);
    private static final Map<RuleCode, MembershipStatus> STATUS_FOR = statusForRule();

    private final RuleSettings rules;
    private final LoggingSettings logging;
    private final BusinessCalendar calendar;

    public ContactRules(RuleSettings rules, LoggingSettings logging, BusinessCalendar calendar) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.logging = Objects.requireNonNull(logging, "logging");
        this.calendar = Objects.requireNonNull(calendar, "calendar");
    }

    /**
     * The client's status in one campaign: the §7 table in order, first match wins. Per-channel
     * suppression does not block membership; it is checked at log time.
     */
    public MembershipDecision membershipStatus(ContactContext context, CampaignFacts campaign, Instant now) {
        return Stream.<Supplier<Optional<Hit>>>of(
                        () -> clientNotActive(context),
                        () -> closedState(context),
                        () -> unreachable(context),
                        () -> allChannelsSuppressed(context),
                        () -> criteriaNotMet(campaign),
                        () -> alreadyConverted(campaign),
                        () -> declined(campaign),
                        () -> campaignCap(campaign),
                        () -> callbackPending(context, now),
                        () -> cooldown(context, now),
                        () -> rollingLimit(context, now),
                        () -> dailyLimit(context, campaign.campaignId(), now))
                .map(Supplier::get)
                .flatMap(Optional::stream)
                .findFirst()
                .map(hit -> new MembershipDecision(STATUS_FOR.get(hit.code()), hit.code(), hit.message(),
                        hit.availableFrom()))
                .orElseGet(MembershipDecision::eligible);
    }

    /**
     * Rules broken by logging this attempt (spec §9).
     *
     * <ul>
     *   <li>INBOUND: none, ever. A closed client walking into a branch can still be recorded.</li>
     *   <li>Hard blocks first. If any applies, only the hard blocks are returned: the request is a
     *       422 whatever else is wrong.</li>
     *   <li>An attempt dated more than {@code backdatedLimitSkipHours} ago gets hard blocks only:
     *       a call made days ago can be recorded, not prevented.</li>
     *   <li>Otherwise every soft violation is returned, so the agent sees them all at once.</li>
     * </ul>
     *
     * @param campaign the campaign the attempt is logged against; {@code null} for none
     */
    public List<RuleViolation> checkLog(ContactContext context, CampaignFacts campaign, Channel channel,
            Direction direction, Instant occurredAt, Instant now) {
        if (direction == Direction.INBOUND) {
            return List.of();
        }
        List<RuleViolation> hard = Stream.of(closedAt(context, occurredAt), clientNotActive(context))
                .flatMap(Optional::stream)
                .map(hit -> hit.violation(true))
                .toList();
        if (!hard.isEmpty()) {
            return hard;
        }
        if (occurredAt.isBefore(now.minus(Duration.ofHours(logging.backdatedLimitSkipHours())))) {
            return List.of();
        }

        List<Optional<Hit>> soft = new ArrayList<>(List.of(unreachable(context), channelSuppressed(context, channel)));
        if (campaign != null) {
            soft.addAll(List.of(declined(campaign), alreadyConverted(campaign), campaignCap(campaign)));
        }
        soft.addAll(List.of(
                callbackPending(context, now),
                cooldown(context, now),
                rollingLimit(context, now),
                dailyLimit(context, campaign == null ? null : campaign.campaignId(), now)));
        return soft.stream().flatMap(Optional::stream).map(hit -> hit.violation(false)).toList();
    }

    // --- the rules, each written once ------------------------------------------------------

    private static Optional<Hit> clientNotActive(ContactContext context) {
        return context.activeAndVerified()
                ? Optional.empty()
                : Hit.of(RuleCode.CLIENT_NOT_ACTIVE, "Client is not active and verified in Client Management");
    }

    /** Membership view: the engagement state says CLOSED. */
    private static Optional<Hit> closedState(ContactContext context) {
        return context.engagement().state() == EngagementState.CLOSED
                ? Hit.of(RuleCode.CLOSED, "Client is closed to outreach")
                : Optional.empty();
    }

    /** Log view: the closure took effect at or before the contact. A genuine earlier call can still be logged. */
    private Optional<Hit> closedAt(ContactContext context, Instant occurredAt) {
        Instant closedAt = context.openClosureAt();
        return closedAt != null && !closedAt.isAfter(occurredAt)
                ? Hit.of(RuleCode.CLOSED, "Client was closed to outreach on " + DAY.format(calendar.dateOf(closedAt)))
                : Optional.empty();
    }

    private static Optional<Hit> unreachable(ContactContext context) {
        return context.engagement().state() == EngagementState.UNREACHABLE
                ? Hit.of(RuleCode.UNREACHABLE, "Client is unreachable after repeated unanswered calls")
                : Optional.empty();
    }

    private static Optional<Hit> allChannelsSuppressed(ContactContext context) {
        return context.suppressedChannels().containsAll(REMOTE_CHANNELS)
                ? Hit.of(RuleCode.ALL_CHANNELS_SUPPRESSED, "Phone, SMS and email are all suppressed")
                : Optional.empty();
    }

    private static Optional<Hit> channelSuppressed(ContactContext context, Channel channel) {
        return context.suppressedChannels().contains(channel)
                ? Hit.of(RuleCode.CHANNEL_SUPPRESSED, channel.label() + " is suppressed for this client")
                : Optional.empty();
    }

    private static Optional<Hit> criteriaNotMet(CampaignFacts campaign) {
        return campaign.criteriaMet()
                ? Optional.empty()
                : Hit.of(RuleCode.CRITERIA_NOT_MET, "Client doesn't meet this campaign's criteria");
    }

    private static Optional<Hit> alreadyConverted(CampaignFacts campaign) {
        return campaign.converted()
                ? Hit.of(RuleCode.ALREADY_CONVERTED, "Already converted in this campaign")
                : Optional.empty();
    }

    private static Optional<Hit> declined(CampaignFacts campaign) {
        return campaign.declined()
                ? Hit.of(RuleCode.DECLINED, "Said not interested in this campaign")
                : Optional.empty();
    }

    private static Optional<Hit> campaignCap(CampaignFacts campaign) {
        return campaign.outboundAttempts() >= campaign.attemptCap()
                ? Hit.of(RuleCode.CAMPAIGN_CAP, "Already tried " + campaign.outboundAttempts() + " of "
                        + campaign.attemptCap() + " times in this campaign")
                : Optional.empty();
    }

    private Optional<Hit> callbackPending(ContactContext context, Instant now) {
        Instant due = context.openCallbackDueAt();
        return due != null && due.isAfter(now)
                ? Hit.of(RuleCode.CALLBACK_PENDING, "Callback scheduled for " + dayTime(due), due)
                : Optional.empty();
    }

    private Optional<Hit> cooldown(ContactContext context, Instant now) {
        Instant until = context.engagement().cooldownUntil();
        return until != null && now.isBefore(until)
                ? Hit.of(RuleCode.COOLDOWN, "Said not interested recently; wait until " + day(until), until)
                : Optional.empty();
    }

    /**
     * At least {@code rollingLimit} outbound attempts in the last {@code rollingWindowDays}. The
     * client is available again once enough attempts leave the window to drop below the limit:
     * the oldest one when exactly at the limit, a later one if earlier overrides went past it.
     */
    private Optional<Hit> rollingLimit(ContactContext context, Instant now) {
        Duration window = Duration.ofDays(rules.rollingWindowDays());
        Instant windowStart = now.minus(window);
        List<Instant> inWindow = context.recentOutbound().stream()
                .map(OutboundAttempt::occurredAt)
                .filter(at -> at.isAfter(windowStart))
                .sorted()
                .toList();
        if (inWindow.size() < rules.rollingLimit()) {
            return Optional.empty();
        }
        Instant availableFrom = inWindow.get(inWindow.size() - rules.rollingLimit()).plus(window);
        return Hit.of(RuleCode.ROLLING_LIMIT, "Contacted " + inWindow.size() + " times in the last "
                + rules.rollingWindowDays() + " days; next possible " + day(availableFrom), availableFrom);
    }

    /**
     * At least {@code dailyLimit} outbound attempts today (SGT) for a different campaign or with
     * no campaign. Follow-ups in the same campaign the same day (Interested, then Converted) are
     * allowed.
     *
     * @param campaignId the campaign being contacted for; {@code null} counts every attempt today
     */
    private Optional<Hit> dailyLimit(ContactContext context, UUID campaignId, Instant now) {
        LocalDate today = calendar.dateOf(now);
        List<Instant> countedToday = context.recentOutbound().stream()
                .filter(attempt -> campaignId == null || !campaignId.equals(attempt.campaignId()))
                .map(OutboundAttempt::occurredAt)
                .filter(at -> calendar.dateOf(at).equals(today))
                .toList();
        if (countedToday.size() < rules.dailyLimit()) {
            return Optional.empty();
        }
        Instant latest = countedToday.stream().max(Comparator.naturalOrder()).orElseThrow();
        return Hit.of(RuleCode.DAILY_LIMIT, "Already contacted today at " + TIME.format(latest.atZone(calendar.zone())),
                calendar.startOf(today.plusDays(1)));
    }

    // --- helpers -------------------------------------------------------------------------

    private String day(Instant instant) {
        return DAY.format(calendar.dateOf(instant));
    }

    private String dayTime(Instant instant) {
        return DAY_TIME.format(instant.atZone(calendar.zone()));
    }

    private static Map<RuleCode, MembershipStatus> statusForRule() {
        Map<RuleCode, MembershipStatus> status = new EnumMap<>(RuleCode.class);
        status.put(RuleCode.CLIENT_NOT_ACTIVE, MembershipStatus.SUPPRESSED);
        status.put(RuleCode.CLOSED, MembershipStatus.SUPPRESSED);
        status.put(RuleCode.UNREACHABLE, MembershipStatus.SUPPRESSED);
        status.put(RuleCode.ALL_CHANNELS_SUPPRESSED, MembershipStatus.SUPPRESSED);
        status.put(RuleCode.CRITERIA_NOT_MET, MembershipStatus.INELIGIBLE);
        status.put(RuleCode.ALREADY_CONVERTED, MembershipStatus.CONVERTED);
        status.put(RuleCode.DECLINED, MembershipStatus.DECLINED);
        status.put(RuleCode.CAMPAIGN_CAP, MembershipStatus.CAPPED);
        status.put(RuleCode.CALLBACK_PENDING, MembershipStatus.CALLBACK_HELD);
        status.put(RuleCode.COOLDOWN, MembershipStatus.LIMITED);
        status.put(RuleCode.ROLLING_LIMIT, MembershipStatus.LIMITED);
        status.put(RuleCode.DAILY_LIMIT, MembershipStatus.LIMITED);
        return Map.copyOf(status);
    }

    private record Hit(RuleCode code, String message, Instant availableFrom) {

        static Optional<Hit> of(RuleCode code, String message) {
            return Optional.of(new Hit(code, message, null));
        }

        static Optional<Hit> of(RuleCode code, String message, Instant availableFrom) {
            return Optional.of(new Hit(code, message, availableFrom));
        }

        RuleViolation violation(boolean hard) {
            return new RuleViolation(code, message, hard, availableFrom);
        }
    }
}
