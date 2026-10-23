package com.scrooge.crm.engagementoutreach.domain.engagement;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementFacts.OpenClosure;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * Derives a client's engagement state from facts (spec §6, ADR 0003). Pure: no database, no
 * clock reads ({@code now} is an argument), so a backdated log, the seed and nightly ageing all
 * give the same answer for the same facts.
 *
 * <pre>
 * open closure                                  -> CLOSED
 * lastActivity = max(relationshipStart, lastReached, lastInbound)
 * whole SGT months inactive &lt; quietAfterMonths   -> ACTIVE
 *                           &lt; dormantAfterMonths -> QUIET
 * failuresSinceDormant &gt;= unreachableAfterFailures -> UNREACHABLE, else DORMANT
 * cooldownUntil = lastNotInterested + cooldown days
 * </pre>
 */
public final class EngagementCalculator {

    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final RuleSettings rules;
    private final BusinessCalendar calendar;

    public EngagementCalculator(RuleSettings rules, BusinessCalendar calendar) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.calendar = Objects.requireNonNull(calendar, "calendar");
    }

    public EngagementResult derive(EngagementFacts facts, Instant now) {
        Activity activity = lastActivity(facts);
        Instant cooldownUntil = facts.lastNotInterestedAt() == null
                ? null
                : facts.lastNotInterestedAt().plus(Duration.ofDays(rules.notInterestedCooldownDays()));
        var result = new ResultBuilder(activity.at(), facts, cooldownUntil);

        OpenClosure closure = facts.openClosure();
        if (closure != null) {
            return result.closed(closure.reason());
        }

        long monthsInactive = calendar.wholeMonthsBetween(activity.at(), now);
        if (monthsInactive < rules.quietAfterMonths()) {
            return result.of(EngagementState.ACTIVE, activity.reason(), activity.text());
        }
        if (monthsInactive < rules.dormantAfterMonths()) {
            return result.of(EngagementState.QUIET, TransitionReason.INACTIVITY_6M,
                    "No contact for " + rules.quietAfterMonths() + " months");
        }
        int failures = facts.failuresSinceDormant();
        if (failures >= rules.unreachableAfterFailures()) {
            return result.dormantOrUnreachable(EngagementState.UNREACHABLE, TransitionReason.FAILED_CALLS_WHILE_DORMANT,
                    failures + " unanswered calls since becoming dormant");
        }
        return result.dormantOrUnreachable(EngagementState.DORMANT, TransitionReason.INACTIVITY_12M,
                "No contact for " + rules.dormantAfterMonths() + " months");
    }

    /**
     * When a client whose last activity was {@code lastActivity} becomes DORMANT: midnight SGT,
     * {@code dormantAfterMonths} calendar months later. Unanswered calls count toward UNREACHABLE
     * only from this instant, so a call made before a later reach can never count.
     */
    public Instant dormantSince(Instant lastActivity) {
        return calendar.startOf(calendar.dateOf(lastActivity).plusMonths(rules.dormantAfterMonths()));
    }

    /** The latest activity and what it was. On a tie, inbound contact is the more specific reason. */
    private Activity lastActivity(EngagementFacts facts) {
        Activity latest = new Activity(calendar.startOf(facts.relationshipStart()),
                TransitionReason.RELATIONSHIP_STARTED, "New client relationship");
        if (facts.lastReachedAt() != null && facts.lastReachedAt().isAfter(latest.at())) {
            latest = new Activity(facts.lastReachedAt(), TransitionReason.CONTACT_REACHED,
                    "Client reached on " + day(facts.lastReachedAt()));
        }
        if (facts.lastInboundAt() != null && !facts.lastInboundAt().isBefore(latest.at())) {
            latest = new Activity(facts.lastInboundAt(), TransitionReason.INBOUND_CONTACT,
                    "Client got in touch on " + day(facts.lastInboundAt()));
        }
        return latest;
    }

    private String day(Instant instant) {
        return DAY_MONTH.format(calendar.dateOf(instant));
    }

    private record Activity(Instant at, TransitionReason reason, String text) {
    }

    private record ResultBuilder(Instant lastActivity, EngagementFacts facts, Instant cooldownUntil) {

        EngagementResult of(EngagementState state, TransitionReason reason, String text) {
            return build(state, null, 0, reason, text);
        }

        EngagementResult dormantOrUnreachable(EngagementState state, TransitionReason reason, String text) {
            return build(state, null, facts.failuresSinceDormant(), reason, text);
        }

        EngagementResult closed(ClosureReason closureReason) {
            return switch (closureReason) {
                case DO_NOT_CONTACT -> build(EngagementState.CLOSED, closureReason, 0, TransitionReason.DO_NOT_CONTACT,
                        "Client asked not to be contacted");
                case CLIENT_DELETED -> build(EngagementState.CLOSED, closureReason, 0, TransitionReason.CLIENT_DELETED,
                        "Client record deleted");
                case DECEASED -> build(EngagementState.CLOSED, closureReason, 0, TransitionReason.ADMIN_CLOSED,
                        "Closed by an admin: client deceased");
                case ACCOUNT_CLOSED -> build(EngagementState.CLOSED, closureReason, 0, TransitionReason.ADMIN_CLOSED,
                        "Closed by an admin: accounts closed");
            };
        }

        private EngagementResult build(EngagementState state, ClosureReason closureReason, int failures,
                TransitionReason reason, String text) {
            return new EngagementResult(state, closureReason, lastActivity, facts.lastReachedAt(),
                    facts.lastAttemptAt(), failures, cooldownUntil, reason, text);
        }
    }
}
