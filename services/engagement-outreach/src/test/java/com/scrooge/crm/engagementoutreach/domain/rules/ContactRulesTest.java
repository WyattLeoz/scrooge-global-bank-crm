package com.scrooge.crm.engagementoutreach.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The contact rules for logging. "Now" is 13 Oct 2026, 14:00 SGT. Each scenario starts from a
 * client nothing stops and changes one or two facts. Defaults: 30-day cooldown, 4 outbound
 * attempts per 30 days, 1 per day.
 */
class ContactRulesTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final Instant NOW = sgt("2026-10-13T14:00");
    private static final Instant TOMORROW_MIDNIGHT = sgt("2026-10-14T00:00");
    private static final RuleSettings SETTINGS = new RuleSettings(30, 4, 30, 1);
    private static final LoggingSettings LOGGING = new LoggingSettings(30, 5, 24, 30, 30);
    private static final BusinessCalendar CALENDAR = new BusinessCalendar(Clock.systemUTC(), SGT);

    private final ContactRules rules = new ContactRules(SETTINGS, LOGGING, CALENDAR);

    private static Instant sgt(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(SGT).toInstant();
    }

    private static ContactContext nothing() {
        return new ContactContext(null, null, null, List.of());
    }

    private static ContactContext closedAt(Instant at) {
        return new ContactContext(at, null, null, List.of());
    }

    private static ContactContext outbound(Instant... at) {
        return new ContactContext(null, null, null, List.of(at));
    }

    private List<RuleViolation> outboundNow(ContactContext context) {
        return rules.checkLog(context, Direction.OUTBOUND, NOW, NOW);
    }

    private static List<RuleCode> codes(List<RuleViolation> violations) {
        return violations.stream().map(RuleViolation::code).toList();
    }

    @Test
    void needsEverySetting() {
        assertThatThrownBy(() -> new ContactRules(null, LOGGING, CALENDAR)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ContactRules(SETTINGS, null, CALENDAR)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ContactRules(SETTINGS, LOGGING, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aClientNothingStopsMayBeContacted() {
        assertThat(outboundNow(nothing())).isEmpty();
    }

    @Test
    void inboundContactIsNeverBlockedEvenForAClosedClient() {
        var everything = new ContactContext(sgt("2026-10-01T09:00"), NOW.plus(Duration.ofHours(2)), NOW,
                List.of(NOW.minus(Duration.ofHours(1))));

        assertThat(rules.checkLog(everything, Direction.INBOUND, NOW, NOW)).isEmpty();
    }

    @Test
    void aClosedClientIsAHardBlockAndHidesEverythingElse() {
        var closedAndBusy = new ContactContext(sgt("2026-10-01T09:00"), NOW.plus(Duration.ofHours(2)), NOW,
                List.of(NOW.minus(Duration.ofHours(1))));

        List<RuleViolation> violations = outboundNow(closedAndBusy);

        assertThat(violations).containsExactly(
                new RuleViolation(RuleCode.CLOSED, "Client was closed to outreach on 1 Oct", true, null));
    }

    @Test
    void aCallMadeBeforeTheClosureCanStillBeLogged() {
        Instant closed = sgt("2026-10-12T10:00");

        assertThat(rules.checkLog(closedAt(closed), Direction.OUTBOUND, closed.minusSeconds(60), NOW)).isEmpty();
        assertThat(codes(rules.checkLog(closedAt(closed), Direction.OUTBOUND, closed, NOW)))
                .containsExactly(RuleCode.CLOSED);
    }

    @Test
    void aLateLogSkipsTheSoftRulesButNotTheClosure() {
        Instant twoDaysAgo = NOW.minus(Duration.ofDays(2));
        var busy = new ContactContext(null, NOW.plus(Duration.ofHours(2)), NOW,
                List.of(NOW.minus(Duration.ofHours(1))));

        assertThat(rules.checkLog(busy, Direction.OUTBOUND, twoDaysAgo, NOW)).isEmpty();
        assertThat(codes(rules.checkLog(closedAt(twoDaysAgo.minusSeconds(1)), Direction.OUTBOUND, twoDaysAgo, NOW)))
                .containsExactly(RuleCode.CLOSED);
    }

    @Test
    void aPendingCallbackHoldsOtherContactUntilItIsDue() {
        Instant due = sgt("2026-10-15T10:30");

        assertThat(outboundNow(new ContactContext(null, due, null, List.of()))).containsExactly(
                new RuleViolation(RuleCode.CALLBACK_PENDING, "Callback scheduled for 15 Oct 10:30", false, due));
        assertThat(outboundNow(new ContactContext(null, NOW, null, List.of()))).isEmpty();
    }

    @Test
    void notInterestedStartsAThirtyDayCooldown() {
        Instant said = sgt("2026-10-01T11:00");
        Instant until = said.plus(Duration.ofDays(30));

        assertThat(outboundNow(new ContactContext(null, null, said, List.of()))).containsExactly(
                new RuleViolation(RuleCode.COOLDOWN, "Said not interested recently; wait until 31 Oct", false, until));
        assertThat(rules.checkLog(new ContactContext(null, null, said, List.of()), Direction.OUTBOUND, until, until))
                .isEmpty();
    }

    @Test
    void theCooldownEndsThirtyDaysAfterTheLastNotInterested() {
        assertThat(rules.cooldownUntil(null)).isNull();
        assertThat(rules.cooldownUntil(NOW)).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void fourOutboundAttemptsInThirtyDaysReachTheRollingLimit() {
        Instant oldest = sgt("2026-09-20T10:00");
        var four = outbound(oldest, sgt("2026-09-28T10:00"), sgt("2026-10-05T10:00"), sgt("2026-10-10T10:00"));

        assertThat(outboundNow(four)).containsExactly(new RuleViolation(RuleCode.ROLLING_LIMIT,
                "Contacted 4 times in the last 30 days; next possible 20 Oct", false, oldest.plus(Duration.ofDays(30))));
        assertThat(outboundNow(outbound(sgt("2026-09-28T10:00"), sgt("2026-10-05T10:00"), sgt("2026-10-10T10:00"))))
                .isEmpty();
    }

    @Test
    void attemptsOlderThanTheWindowDoNotCount() {
        var three = outbound(sgt("2026-09-01T10:00"), sgt("2026-09-28T10:00"), sgt("2026-10-05T10:00"),
                sgt("2026-10-10T10:00"));

        assertThat(outboundNow(three)).isEmpty();
    }

    @Test
    void anOverrideBeyondTheLimitPushesTheNextPossibleDateBack() {
        Instant second = sgt("2026-09-25T10:00");
        var five = outbound(sgt("2026-09-20T10:00"), second, sgt("2026-09-28T10:00"), sgt("2026-10-05T10:00"),
                sgt("2026-10-10T10:00"));

        assertThat(outboundNow(five).getFirst().availableFrom()).isEqualTo(second.plus(Duration.ofDays(30)));
    }

    @Test
    void oneOutboundAttemptTodayReachesTheDailyLimitUntilMidnightSgt() {
        var morning = outbound(sgt("2026-10-13T09:15"));

        assertThat(outboundNow(morning)).containsExactly(new RuleViolation(RuleCode.DAILY_LIMIT,
                "Already contacted today at 09:15", false, TOMORROW_MIDNIGHT));
        assertThat(outboundNow(outbound(sgt("2026-10-12T23:59")))).isEmpty();
    }

    @Test
    void everySoftViolationIsReportedAtOnce() {
        var busy = new ContactContext(null, NOW.plus(Duration.ofHours(2)), sgt("2026-10-01T11:00"),
                List.of(sgt("2026-09-20T10:00"), sgt("2026-09-28T10:00"), sgt("2026-10-05T10:00"),
                        sgt("2026-10-13T09:00")));

        assertThat(codes(outboundNow(busy))).containsExactly(RuleCode.CALLBACK_PENDING, RuleCode.COOLDOWN,
                RuleCode.ROLLING_LIMIT, RuleCode.DAILY_LIMIT);
    }
}
