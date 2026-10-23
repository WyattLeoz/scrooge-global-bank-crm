package com.scrooge.crm.engagementoutreach.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.engagement.TransitionReason;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.CampaignFacts;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Spec §7 (membership) and §9 (logging). "Now" is 13 Oct 2026, 14:00 SGT. Each scenario starts
 * from a client who is eligible for everything and changes one or two facts.
 */
class ContactRulesTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final Instant NOW = sgt("2026-10-13T14:00");
    private static final Instant TOMORROW_MIDNIGHT = sgt("2026-10-14T00:00");
    private static final UUID FD_PROMO = UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final UUID BUSINESS = UUID.fromString("10000000-0000-4000-8000-000000000002");

    private final ContactRules rules = new ContactRules(
            new RuleSettings(6, 12, 3, 30, 4, 30, 1),
            new LoggingSettings(30, 5, 24, 30, 30),
            new BusinessCalendar(Clock.systemUTC(), SGT));

    private static Instant sgt(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(SGT).toInstant();
    }

    /** A client nothing stops: active, verified, ACTIVE engagement, no history. */
    private static Client client() {
        return new Client();
    }

    /** Eligible campaign facts for the FD promo: criteria met, 0 of 3 attempts used. */
    private static CampaignFacts campaign() {
        return new CampaignFacts(FD_PROMO, 3, 0, false, false, true);
    }

    @Nested
    class Membership {

        @Test
        void aClientNothingStopsIsEligible() {
            MembershipDecision decision = rules.membershipStatus(client().build(), campaign(), NOW);

            assertThat(decision).isEqualTo(new MembershipDecision(MembershipStatus.ELIGIBLE, null, null, null));
        }

        static Stream<Arguments> eachRowOfTheTable() {
            CampaignFacts base = new CampaignFacts(FD_PROMO, 3, 0, false, false, true);
            return Stream.of(
                    row("not active or verified", c -> c.inactive(), base,
                            MembershipStatus.SUPPRESSED, RuleCode.CLIENT_NOT_ACTIVE, null),
                    row("closed", c -> c.state(EngagementState.CLOSED), base,
                            MembershipStatus.SUPPRESSED, RuleCode.CLOSED, null),
                    row("unreachable", c -> c.state(EngagementState.UNREACHABLE), base,
                            MembershipStatus.SUPPRESSED, RuleCode.UNREACHABLE, null),
                    row("all remote channels suppressed", c -> c.suppress(Channel.PHONE, Channel.SMS, Channel.EMAIL), base,
                            MembershipStatus.SUPPRESSED, RuleCode.ALL_CHANNELS_SUPPRESSED, null),
                    row("criteria not met", c -> c, new CampaignFacts(FD_PROMO, 3, 0, false, false, false),
                            MembershipStatus.INELIGIBLE, RuleCode.CRITERIA_NOT_MET, null),
                    row("converted", c -> c, new CampaignFacts(FD_PROMO, 3, 1, true, false, true),
                            MembershipStatus.CONVERTED, RuleCode.ALREADY_CONVERTED, null),
                    row("declined", c -> c, new CampaignFacts(FD_PROMO, 3, 1, false, true, true),
                            MembershipStatus.DECLINED, RuleCode.DECLINED, null),
                    row("cap reached", c -> c, new CampaignFacts(FD_PROMO, 3, 3, false, false, true),
                            MembershipStatus.CAPPED, RuleCode.CAMPAIGN_CAP, null),
                    row("callback due later", c -> c.callbackDue(sgt("2026-10-15T10:00")), base,
                            MembershipStatus.CALLBACK_HELD, RuleCode.CALLBACK_PENDING, sgt("2026-10-15T10:00")),
                    row("in cooldown", c -> c.cooldownUntil(sgt("2026-10-31T09:00")), base,
                            MembershipStatus.LIMITED, RuleCode.COOLDOWN, sgt("2026-10-31T09:00")),
                    row("rolling limit", c -> c.outbound("2026-09-20T10:00", null).outbound("2026-09-25T10:00", BUSINESS)
                                    .outbound("2026-10-01T10:00", null).outbound("2026-10-05T10:00", BUSINESS), base,
                            MembershipStatus.LIMITED, RuleCode.ROLLING_LIMIT, sgt("2026-10-20T10:00")),
                    row("daily limit", c -> c.outbound("2026-10-13T10:42", BUSINESS), base,
                            MembershipStatus.LIMITED, RuleCode.DAILY_LIMIT, TOMORROW_MIDNIGHT));
        }

        private static Arguments row(String name, UnaryOperator<Client> setup, CampaignFacts campaign,
                MembershipStatus status, RuleCode rule, Instant availableFrom) {
            return Arguments.of(name, setup, campaign, status, rule, availableFrom);
        }

        @ParameterizedTest(name = "{0} -> {3}")
        @MethodSource("eachRowOfTheTable")
        void eachRowOfTheTable(String name, UnaryOperator<Client> setup, CampaignFacts campaign,
                MembershipStatus status, RuleCode rule, Instant availableFrom) {
            MembershipDecision decision = rules.membershipStatus(setup.apply(client()).build(), campaign, NOW);

            assertThat(decision.status()).isEqualTo(status);
            assertThat(decision.rule()).isEqualTo(rule);
            assertThat(decision.reason()).isNotBlank();
            assertThat(decision.availableFrom()).isEqualTo(availableFrom);
        }

        /** Each pair: the first rule is earlier in the table, so it wins over the second. */
        static Stream<Arguments> firstMatchWins() {
            return Stream.of(
                    Arguments.of("not active beats closed",
                            client().inactive().state(EngagementState.CLOSED), campaign(), RuleCode.CLIENT_NOT_ACTIVE),
                    Arguments.of("closed beats cap",
                            client().state(EngagementState.CLOSED), new CampaignFacts(FD_PROMO, 3, 3, false, false, true),
                            RuleCode.CLOSED),
                    Arguments.of("unreachable beats all-suppressed",
                            client().state(EngagementState.UNREACHABLE).suppress(Channel.PHONE, Channel.SMS, Channel.EMAIL),
                            campaign(), RuleCode.UNREACHABLE),
                    Arguments.of("all-suppressed beats criteria",
                            client().suppress(Channel.PHONE, Channel.SMS, Channel.EMAIL),
                            new CampaignFacts(FD_PROMO, 3, 0, false, false, false), RuleCode.ALL_CHANNELS_SUPPRESSED),
                    Arguments.of("criteria beats converted",
                            client(), new CampaignFacts(FD_PROMO, 3, 1, true, false, false), RuleCode.CRITERIA_NOT_MET),
                    Arguments.of("converted beats declined",
                            client(), new CampaignFacts(FD_PROMO, 3, 2, true, true, true), RuleCode.ALREADY_CONVERTED),
                    Arguments.of("declined beats cap",
                            client(), new CampaignFacts(FD_PROMO, 3, 3, false, true, true), RuleCode.DECLINED),
                    Arguments.of("cap beats callback",
                            client().callbackDue(sgt("2026-10-15T10:00")),
                            new CampaignFacts(FD_PROMO, 3, 3, false, false, true), RuleCode.CAMPAIGN_CAP),
                    Arguments.of("callback beats cooldown",
                            client().callbackDue(sgt("2026-10-15T10:00")).cooldownUntil(sgt("2026-10-31T09:00")),
                            campaign(), RuleCode.CALLBACK_PENDING),
                    Arguments.of("cooldown beats rolling limit",
                            client().cooldownUntil(sgt("2026-10-31T09:00")).outbound("2026-10-01T10:00", null)
                                    .outbound("2026-10-02T10:00", null).outbound("2026-10-03T10:00", null)
                                    .outbound("2026-10-04T10:00", null),
                            campaign(), RuleCode.COOLDOWN),
                    Arguments.of("rolling limit beats daily limit",
                            client().outbound("2026-10-01T10:00", null).outbound("2026-10-02T10:00", null)
                                    .outbound("2026-10-03T10:00", null).outbound("2026-10-13T09:00", BUSINESS),
                            campaign(), RuleCode.ROLLING_LIMIT));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("firstMatchWins")
        void firstMatchWins(String name, Client client, CampaignFacts campaign, RuleCode expected) {
            assertThat(rules.membershipStatus(client.build(), campaign, NOW).rule()).isEqualTo(expected);
        }

        @Test
        void suppressingOneChannelDoesNotBlockMembership() {
            MembershipDecision decision = rules.membershipStatus(client().suppress(Channel.PHONE).build(), campaign(), NOW);

            assertThat(decision.status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void anOverdueCallbackDoesNotHoldTheClient() {
            MembershipDecision decision = rules.membershipStatus(
                    client().callbackDue(sgt("2026-10-13T09:00")).build(), campaign(), NOW);

            assertThat(decision.status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void anExpiredCooldownNoLongerLimits() {
            MembershipDecision decision = rules.membershipStatus(
                    client().cooldownUntil(sgt("2026-10-13T13:59")).build(), campaign(), NOW);

            assertThat(decision.status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void rollingLimitMessageSaysWhenTheClientIsFreeAgain() {
            Client busy = client().outbound("2026-09-20T10:00", null).outbound("2026-09-25T10:00", null)
                    .outbound("2026-10-01T10:00", null).outbound("2026-10-05T10:00", null);

            assertThat(rules.membershipStatus(busy.build(), campaign(), NOW).reason())
                    .isEqualTo("Contacted 4 times in the last 30 days; next possible 20 Oct");
        }
    }

    @Nested
    class RollingLimit {

        @Test
        void threeAttemptsInTheWindowAreFine() {
            Client client = client().outbound("2026-09-20T10:00", null).outbound("2026-09-25T10:00", null)
                    .outbound("2026-10-01T10:00", null);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void attemptsOlderThanTheWindowDoNotCount() {
            // 13 Sep 14:00 SGT is exactly 30 days ago: outside the window.
            Client client = client().outbound("2026-09-13T14:00", null).outbound("2026-09-25T10:00", null)
                    .outbound("2026-10-01T10:00", null).outbound("2026-10-05T10:00", null);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void pastTheLimitThroughOverridesWaitsForEnoughAttemptsToLeave() {
            // Five in the window with a limit of four: free once the two oldest have left.
            Client client = client().outbound("2026-09-20T10:00", null).outbound("2026-09-22T10:00", null)
                    .outbound("2026-09-25T10:00", null).outbound("2026-10-01T10:00", null)
                    .outbound("2026-10-05T10:00", null);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).availableFrom())
                    .isEqualTo(sgt("2026-10-22T10:00"));
        }
    }

    @Nested
    class DailyLimit {

        @Test
        void sameCampaignFollowUpTheSameDayIsAllowed() {
            // Interested at 10:42, now logging Converted in the same campaign.
            Client client = client().outbound("2026-10-13T10:42", FD_PROMO);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).status()).isEqualTo(MembershipStatus.ELIGIBLE);
            assertThat(rules.checkLog(client.build(), new CampaignFacts(FD_PROMO, 3, 1, false, false, true),
                    Channel.PHONE, Direction.OUTBOUND, NOW, NOW)).isEmpty();
        }

        @Test
        void aDifferentCampaignTheSameDayIsLimitedUntilMidnightSgt() {
            Client client = client().outbound("2026-10-13T10:42", BUSINESS);

            List<RuleViolation> violations = rules.checkLog(client.build(), campaign(), Channel.PHONE,
                    Direction.OUTBOUND, NOW, NOW);

            assertThat(violations).containsExactly(new RuleViolation(RuleCode.DAILY_LIMIT,
                    "Already contacted today at 10:42", false, TOMORROW_MIDNIGHT));
        }

        @Test
        void aContactWithNoCampaignCountsAgainstEveryCampaign() {
            Client client = client().outbound("2026-10-13T09:15", null);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).rule()).isEqualTo(RuleCode.DAILY_LIMIT);
        }

        @Test
        void aLogWithNoCampaignCountsEveryContactToday() {
            Client client = client().outbound("2026-10-13T09:15", FD_PROMO);

            assertThat(rules.checkLog(client.build(), null, Channel.PHONE, Direction.OUTBOUND, NOW, NOW))
                    .extracting(RuleViolation::code).containsExactly(RuleCode.DAILY_LIMIT);
        }

        @Test
        void yesterdayInSgtDoesNotCountEvenIfItIsTodayInUtc() {
            // 12 Oct 23:59 SGT is 12 Oct 15:59 UTC; "today" is the SGT day.
            Client client = client().outbound("2026-10-12T23:59", BUSINESS);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).status()).isEqualTo(MembershipStatus.ELIGIBLE);
        }

        @Test
        void messageNamesTheLatestContactToday() {
            Client client = client().outbound("2026-10-13T09:15", BUSINESS).outbound("2026-10-13T11:30", null);

            assertThat(rules.membershipStatus(client.build(), campaign(), NOW).reason())
                    .isEqualTo("Already contacted today at 11:30");
        }
    }

    @Nested
    class Logging {

        @Test
        void inboundIsNeverBlockedEvenForAClosedClient() {
            Client closed = client().state(EngagementState.CLOSED).closedAt(sgt("2026-10-01T09:00")).inactive();

            assertThat(rules.checkLog(closed.build(), null, Channel.BRANCH, Direction.INBOUND, NOW, NOW)).isEmpty();
        }

        @Test
        void outboundAfterClosureIsAHardBlock() {
            Client closed = client().state(EngagementState.CLOSED).closedAt(sgt("2026-10-01T09:00"));

            assertThat(rules.checkLog(closed.build(), null, Channel.PHONE, Direction.OUTBOUND, NOW, NOW))
                    .containsExactly(new RuleViolation(RuleCode.CLOSED, "Client was closed to outreach on 1 Oct", true, null));
        }

        @Test
        void outboundAtTheMomentOfClosureIsBlocked() {
            Instant closedAt = sgt("2026-10-13T11:00");
            Client closed = client().state(EngagementState.CLOSED).closedAt(closedAt);

            assertThat(rules.checkLog(closed.build(), null, Channel.PHONE, Direction.OUTBOUND, closedAt, NOW))
                    .extracting(RuleViolation::code).containsExactly(RuleCode.CLOSED);
        }

        @Test
        void aGenuineCallMadeBeforeTheClosureCanStillBeLogged() {
            Client closed = client().state(EngagementState.CLOSED).closedAt(sgt("2026-10-13T11:00"));

            assertThat(rules.checkLog(closed.build(), null, Channel.PHONE, Direction.OUTBOUND,
                    sgt("2026-10-13T10:59"), NOW)).isEmpty();
        }

        @Test
        void backdatedPastTheClosureIsStillBlocked() {
            Client closed = client().state(EngagementState.CLOSED).closedAt(sgt("2026-10-01T09:00"));

            assertThat(rules.checkLog(closed.build(), null, Channel.PHONE, Direction.OUTBOUND,
                    sgt("2026-10-05T10:00"), NOW)).extracting(RuleViolation::code).containsExactly(RuleCode.CLOSED);
        }

        @Test
        void inactiveClientIsAHardBlock() {
            assertThat(rules.checkLog(client().inactive().build(), null, Channel.PHONE, Direction.OUTBOUND, NOW, NOW))
                    .containsExactly(new RuleViolation(RuleCode.CLIENT_NOT_ACTIVE,
                            "Client is not active and verified in Client Management", true, null));
        }

        @Test
        void hardBlocksHideSoftViolations() {
            Client client = client().inactive().closedAt(sgt("2026-10-01T09:00")).suppress(Channel.PHONE)
                    .outbound("2026-10-13T10:00", BUSINESS);

            assertThat(rules.checkLog(client.build(), campaign(), Channel.PHONE, Direction.OUTBOUND, NOW, NOW))
                    .extracting(RuleViolation::code, RuleViolation::hard)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(RuleCode.CLOSED, true),
                            org.assertj.core.groups.Tuple.tuple(RuleCode.CLIENT_NOT_ACTIVE, true));
        }

        @Test
        void everySoftViolationIsReportedAtOnceInTableOrder() {
            Client client = client().state(EngagementState.UNREACHABLE).suppress(Channel.PHONE)
                    .callbackDue(sgt("2026-10-15T10:00")).cooldownUntil(sgt("2026-10-31T09:00"))
                    .outbound("2026-10-01T10:00", null).outbound("2026-10-02T10:00", null)
                    .outbound("2026-10-03T10:00", null).outbound("2026-10-13T10:42", BUSINESS);
            CampaignFacts exhausted = new CampaignFacts(FD_PROMO, 3, 3, true, true, true);

            List<RuleViolation> violations = rules.checkLog(client.build(), exhausted, Channel.PHONE,
                    Direction.OUTBOUND, NOW, NOW);

            assertThat(violations).extracting(RuleViolation::code).containsExactly(
                    RuleCode.UNREACHABLE, RuleCode.CHANNEL_SUPPRESSED, RuleCode.DECLINED, RuleCode.ALREADY_CONVERTED,
                    RuleCode.CAMPAIGN_CAP, RuleCode.CALLBACK_PENDING, RuleCode.COOLDOWN, RuleCode.ROLLING_LIMIT,
                    RuleCode.DAILY_LIMIT);
            assertThat(violations).noneMatch(RuleViolation::hard);
            assertThat(violations).extracting(RuleViolation::message).contains(
                    "Phone is suppressed for this client",
                    "Already tried 3 of 3 times in this campaign",
                    "Callback scheduled for 15 Oct 10:00",
                    "Said not interested recently; wait until 31 Oct");
        }

        @Test
        void campaignRulesAreSkippedWithoutACampaign() {
            assertThat(rules.checkLog(client().build(), null, Channel.EMAIL, Direction.OUTBOUND, NOW, NOW)).isEmpty();
        }

        @Test
        void onlyTheChannelUsedMatters() {
            Client client = client().suppress(Channel.SMS);

            assertThat(rules.checkLog(client.build(), campaign(), Channel.PHONE, Direction.OUTBOUND, NOW, NOW)).isEmpty();
            assertThat(rules.checkLog(client.build(), campaign(), Channel.SMS, Direction.OUTBOUND, NOW, NOW))
                    .extracting(RuleViolation::message).containsExactly("SMS is suppressed for this client");
            assertThat(rules.checkLog(client().suppress(Channel.EMAIL).build(), null, Channel.EMAIL,
                    Direction.OUTBOUND, NOW, NOW)).extracting(RuleViolation::message)
                    .containsExactly("Email is suppressed for this client");
        }

        @Test
        void aBranchVisitIsNeverChannelSuppressed() {
            Client client = client().suppress(Channel.PHONE, Channel.SMS, Channel.EMAIL);

            assertThat(rules.checkLog(client.build(), null, Channel.BRANCH, Direction.OUTBOUND, NOW, NOW)).isEmpty();
        }

        @Test
        void backdatedMoreThan24HoursSkipsTheLimits() {
            // Three days ago, past the cap, during a cooldown and over the limits: recorded, not prevented.
            Client client = client().state(EngagementState.UNREACHABLE).suppress(Channel.PHONE)
                    .cooldownUntil(sgt("2026-10-31T09:00")).outbound("2026-10-13T10:42", BUSINESS);

            assertThat(rules.checkLog(client.build(), new CampaignFacts(FD_PROMO, 3, 3, false, false, true),
                    Channel.PHONE, Direction.OUTBOUND, NOW.minus(Duration.ofDays(3)), NOW)).isEmpty();
        }

        @Test
        void exactly24HoursAgoIsStillChecked() {
            Client client = client().outbound("2026-10-13T10:42", BUSINESS);

            assertThat(rules.checkLog(client.build(), campaign(), Channel.PHONE, Direction.OUTBOUND,
                    NOW.minus(Duration.ofHours(24)), NOW)).extracting(RuleViolation::code)
                    .containsExactly(RuleCode.DAILY_LIMIT);
        }
    }

    /** Test builder for {@link ContactContext}; starts from a client nothing stops. */
    static final class Client {

        private EngagementState state = EngagementState.ACTIVE;
        private Instant cooldownUntil;
        private Instant closedAt;
        private boolean activeAndVerified = true;
        private final Set<Channel> suppressed = EnumSet.noneOf(Channel.class);
        private Instant callbackDue;
        private final List<OutboundAttempt> outbound = new ArrayList<>();

        Client state(EngagementState value) {
            state = value;
            return this;
        }

        Client cooldownUntil(Instant value) {
            cooldownUntil = value;
            return this;
        }

        Client closedAt(Instant value) {
            closedAt = value;
            return this;
        }

        Client inactive() {
            activeAndVerified = false;
            return this;
        }

        Client suppress(Channel... channels) {
            suppressed.addAll(List.of(channels));
            return this;
        }

        Client callbackDue(Instant value) {
            callbackDue = value;
            return this;
        }

        Client outbound(String sgtDateTime, UUID campaignId) {
            outbound.add(new OutboundAttempt(sgt(sgtDateTime), campaignId));
            return this;
        }

        ContactContext build() {
            EngagementResult engagement = new EngagementResult(state, null, NOW, null, null, 0, cooldownUntil,
                    TransitionReason.CONTACT_REACHED, "test");
            return new ContactContext(engagement, closedAt, activeAndVerified, suppressed, callbackDue, outbound);
        }

        @Override
        public String toString() {
            return "client";
        }
    }
}
