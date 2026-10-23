package com.scrooge.crm.engagementoutreach.domain.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementFacts.OpenClosure;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Spec §6 as tables. "Now" is fixed at 13 Oct 2026, 10:00 SGT; every instant below is written
 * in SGT so the month boundaries read the way an agent would read them.
 */
class EngagementCalculatorTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final Instant NOW = sgt("2026-10-13T10:00");
    private static final RuleSettings RULES = new RuleSettings(6, 12, 3, 30, 4, 30, 1);
    private static final LocalDate LONG_AGO = LocalDate.of(2015, 1, 1);

    private final EngagementCalculator calculator = calculator(RULES);

    private static EngagementCalculator calculator(RuleSettings rules) {
        // The clock is never read by derive(); now is passed explicitly.
        return new EngagementCalculator(rules, new BusinessCalendar(Clock.systemUTC(), SGT));
    }

    private static Instant sgt(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(SGT).toInstant();
    }

    private static Instant sgtOrNull(String localDateTime) {
        return localDateTime == null ? null : sgt(localDateTime);
    }

    private static EngagementFacts facts(LocalDate start, Instant reached, Instant inbound, int failures) {
        return new EngagementFacts(start, reached, inbound, reached, failures, null, null);
    }

    private EngagementResult derive(EngagementFacts facts) {
        return calculator.derive(facts, NOW);
    }

    @Nested
    class NewClient {

        @ParameterizedTest(name = "joined {0} -> {1}")
        @CsvSource({
                "2026-10-13, ACTIVE",   // joined today
                "2026-04-14, ACTIVE",   // one day short of six months
                "2026-04-13, QUIET",    // exactly six months
                "2025-10-14, QUIET",    // one day short of twelve months
                "2025-10-13, DORMANT",  // exactly twelve months
        })
        void ageingWithNoContactAtAll(LocalDate joined, EngagementState expected) {
            EngagementResult result = derive(facts(joined, null, null, 0));

            assertThat(result.state()).isEqualTo(expected);
            assertThat(result.lastActivityAt()).isEqualTo(joined.atStartOfDay(SGT).toInstant());
        }

        @Test
        void activeBecauseTheRelationshipIsNew() {
            EngagementResult result = derive(facts(LocalDate.of(2026, 9, 1), null, null, 0));

            assertThat(result.reasonCode()).isEqualTo(TransitionReason.RELATIONSHIP_STARTED);
            assertThat(result.lastSuccessfulContactAt()).isNull();
            assertThat(result.lastAttemptAt()).isNull();
        }
    }

    @Nested
    class Inactivity {

        @ParameterizedTest(name = "last reached {0} SGT -> {1}")
        @CsvSource({
                "2026-10-02T15:00, ACTIVE,  CONTACT_REACHED",
                "2026-04-14T00:30, ACTIVE,  CONTACT_REACHED",  // 6 months short by one day...
                "2026-04-13T23:30, QUIET,   INACTIVITY_6M",    // ...and exactly 6 months, half an hour earlier
                "2025-10-14T09:00, QUIET,   INACTIVITY_6M",
                "2025-10-13T23:00, DORMANT, INACTIVITY_12M",
                "2024-01-01T09:00, DORMANT, INACTIVITY_12M",
        })
        void stateFollowsWholeSgtMonthsSinceLastReach(String reached, EngagementState state, TransitionReason reason) {
            EngagementResult result = derive(facts(LONG_AGO, sgt(reached), null, 0));

            assertThat(result.state()).isEqualTo(state);
            assertThat(result.reasonCode()).isEqualTo(reason);
            assertThat(result.lastActivityAt()).isEqualTo(sgt(reached));
        }

        @Test
        void monthsAreCountedOnSgtDatesNotUtcDates() {
            // 13 Apr 16:30 UTC is 14 Apr 00:30 SGT: still one day short of six months in Singapore.
            Instant reached = Instant.parse("2026-04-13T16:30:00Z");

            assertThat(derive(facts(LONG_AGO, reached, null, 0)).state()).isEqualTo(EngagementState.ACTIVE);
        }

        @Test
        void reasonTextsNameTheThreshold() {
            assertThat(derive(facts(LONG_AGO, sgt("2026-02-01T10:00"), null, 0)).reasonText())
                    .isEqualTo("No contact for 6 months");
            assertThat(derive(facts(LONG_AGO, sgt("2025-02-01T10:00"), null, 0)).reasonText())
                    .isEqualTo("No contact for 12 months");
            assertThat(derive(facts(LONG_AGO, sgt("2026-10-02T10:00"), null, 0)).reasonText())
                    .isEqualTo("Client reached on 2 Oct");
        }

        @Test
        void thresholdsComeFromSettings() {
            EngagementCalculator strict = calculator(new RuleSettings(3, 6, 2, 30, 4, 30, 1));
            EngagementFacts reachedFourMonthsAgo = facts(LONG_AGO, sgt("2026-06-13T10:00"), null, 0);

            assertThat(strict.derive(reachedFourMonthsAgo, NOW).state()).isEqualTo(EngagementState.QUIET);
            assertThat(derive(reachedFourMonthsAgo).state()).isEqualTo(EngagementState.ACTIVE);
        }
    }

    @Nested
    class Unreachable {

        private static final Instant DORMANT_REACH = sgt("2025-06-01T10:00");

        @ParameterizedTest(name = "{0} failures while dormant -> {1}")
        @CsvSource({"0, DORMANT", "2, DORMANT", "3, UNREACHABLE", "5, UNREACHABLE"})
        void threeUnansweredCallsWhileDormantMakeUnreachable(int failures, EngagementState expected) {
            EngagementResult result = derive(facts(LONG_AGO, DORMANT_REACH, null, failures));

            assertThat(result.state()).isEqualTo(expected);
            assertThat(result.failedAttemptsSinceDormant()).isEqualTo(failures);
        }

        @Test
        void unreachableExplainsItself() {
            EngagementResult result = derive(facts(LONG_AGO, DORMANT_REACH, null, 3));

            assertThat(result.reasonCode()).isEqualTo(TransitionReason.FAILED_CALLS_WHILE_DORMANT);
            assertThat(result.reasonText()).isEqualTo("3 unanswered calls since becoming dormant");
        }

        @Test
        void failuresAreIgnoredUnlessDormant() {
            // The loader counts from dormantSince, so this can't really happen; if it did, the
            // reach wins and the count isn't reported.
            EngagementResult result = derive(facts(LONG_AGO, sgt("2026-09-01T10:00"), null, 5));

            assertThat(result.state()).isEqualTo(EngagementState.ACTIVE);
            assertThat(result.failedAttemptsSinceDormant()).isZero();
        }

        @Test
        void aReachAfterUnreachableMakesActiveAgain() {
            EngagementResult result = derive(facts(LONG_AGO, sgt("2026-10-13T09:30"), null, 3));

            assertThat(result.state()).isEqualTo(EngagementState.ACTIVE);
            assertThat(result.reasonCode()).isEqualTo(TransitionReason.CONTACT_REACHED);
        }

        @Test
        void anInboundVisitMakesActiveEvenFromUnreachable() {
            EngagementResult result = derive(facts(LONG_AGO, DORMANT_REACH, sgt("2026-10-12T14:00"), 4));

            assertThat(result.state()).isEqualTo(EngagementState.ACTIVE);
            assertThat(result.reasonCode()).isEqualTo(TransitionReason.INBOUND_CONTACT);
            assertThat(result.reasonText()).isEqualTo("Client got in touch on 12 Oct");
            assertThat(result.lastActivityAt()).isEqualTo(sgt("2026-10-12T14:00"));
            assertThat(result.lastSuccessfulContactAt()).isEqualTo(DORMANT_REACH);
        }

        @Test
        void aBackdatedNoAnswerOlderThanTheLatestReachChangesNothing() {
            // Logged today but dated before last week's reach: the loader's window starts at
            // dormantSince(last reach), which is a year away, so the count stays 0.
            Instant lastReach = sgt("2026-10-06T10:00");
            assertThat(calculator.dormantSince(lastReach)).isAfter(NOW);

            EngagementResult result = derive(facts(LONG_AGO, lastReach, null, 0));

            assertThat(result.state()).isEqualTo(EngagementState.ACTIVE);
        }
    }

    @Nested
    class DormantSince {

        @ParameterizedTest(name = "last activity {0} -> dormant from {1}")
        @CsvSource({
                "2025-10-13T23:30, 2026-10-13",
                "2025-08-31T10:00, 2026-08-31",
                "2024-02-29T10:00, 2025-02-28",  // leap day clamps to month end
        })
        void isMidnightSgtTwelveCalendarMonthsLater(String lastActivity, LocalDate expected) {
            assertThat(calculator.dormantSince(sgt(lastActivity))).isEqualTo(expected.atStartOfDay(SGT).toInstant());
        }

        @Test
        void agreesWithTheMonthCountUsedForTheState() {
            Instant lastActivity = sgt("2025-10-13T23:30");
            Instant dormantSince = calculator.dormantSince(lastActivity);

            assertThat(calculator.derive(facts(LONG_AGO, lastActivity, null, 0), dormantSince.minusSeconds(1)).state())
                    .isEqualTo(EngagementState.QUIET);
            assertThat(calculator.derive(facts(LONG_AGO, lastActivity, null, 0), dormantSince).state())
                    .isEqualTo(EngagementState.DORMANT);
        }
    }

    @Nested
    class LastActivity {

        @ParameterizedTest(name = "joined {0}, reached {1}, inbound {2} -> {3}")
        @CsvSource(nullValues = "-", value = {
                "2015-01-01, 2026-10-01T10:00, 2026-09-01T10:00, CONTACT_REACHED, 2026-10-01T10:00",
                "2015-01-01, 2026-09-01T10:00, 2026-10-01T10:00, INBOUND_CONTACT, 2026-10-01T10:00",
                "2015-01-01, 2026-10-01T10:00, 2026-10-01T10:00, INBOUND_CONTACT, 2026-10-01T10:00",  // same contact: inbound is more specific
                "2015-01-01, -,                2026-10-01T10:00, INBOUND_CONTACT, 2026-10-01T10:00",
                // A contact dated before the relationship started (migrated history) doesn't move activity back.
                "2026-09-01, 2026-06-01T10:00, -,                RELATIONSHIP_STARTED, 2026-09-01T00:00",
        })
        void isTheLatestOfStartReachAndInbound(LocalDate joined, String reached, String inbound,
                TransitionReason reason, String expected) {
            EngagementResult result = derive(facts(joined, sgtOrNull(reached), sgtOrNull(inbound), 0));

            assertThat(result.reasonCode()).isEqualTo(reason);
            assertThat(result.lastActivityAt()).isEqualTo(sgt(expected));
        }
    }

    @Nested
    class Closure {

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({
                "DO_NOT_CONTACT, DO_NOT_CONTACT, Client asked not to be contacted",
                "CLIENT_DELETED, CLIENT_DELETED, Client record deleted",
                "DECEASED,       ADMIN_CLOSED,   'Closed by an admin: client deceased'",
                "ACCOUNT_CLOSED, ADMIN_CLOSED,   'Closed by an admin: accounts closed'",
        })
        void anOpenClosureWinsOverEverything(ClosureReason closureReason, TransitionReason reason, String text) {
            // Reached an hour ago, so without the closure this client would be ACTIVE.
            EngagementFacts facts = new EngagementFacts(LONG_AGO, sgt("2026-10-13T09:00"), sgt("2026-10-13T09:00"),
                    sgt("2026-10-13T09:00"), 4, null, new OpenClosure(closureReason, sgt("2026-10-13T09:30")));

            EngagementResult result = derive(facts);

            assertThat(result.state()).isEqualTo(EngagementState.CLOSED);
            assertThat(result.closureReason()).isEqualTo(closureReason);
            assertThat(result.reasonCode()).isEqualTo(reason);
            assertThat(result.reasonText()).isEqualTo(text);
            assertThat(result.failedAttemptsSinceDormant()).isZero();
            assertThat(result.lastActivityAt()).isEqualTo(sgt("2026-10-13T09:00"));
        }

        @Test
        void closureReasonIsOnlySetWhenClosed() {
            assertThat(derive(facts(LONG_AGO, sgt("2026-10-01T10:00"), null, 0)).closureReason()).isNull();
        }
    }

    @Nested
    class Cooldown {

        @Test
        void runsThirtyDaysFromTheLatestNotInterested() {
            Instant declined = sgt("2026-10-01T11:15");
            EngagementFacts facts = new EngagementFacts(LONG_AGO, declined, null, declined, 0, declined, null);

            assertThat(derive(facts).cooldownUntil()).isEqualTo(sgt("2026-10-31T11:15"));
        }

        @Test
        void isAbsentWhenTheClientNeverDeclined() {
            assertThat(derive(facts(LONG_AGO, sgt("2026-10-01T10:00"), null, 0)).cooldownUntil()).isNull();
        }

        @Test
        void isStillReportedForAClosedClient() {
            Instant declined = sgt("2026-10-01T11:15");
            EngagementFacts facts = new EngagementFacts(LONG_AGO, declined, null, declined, 0, declined,
                    new OpenClosure(ClosureReason.DO_NOT_CONTACT, declined));

            assertThat(derive(facts).cooldownUntil()).isEqualTo(sgt("2026-10-31T11:15"));
        }
    }
}
