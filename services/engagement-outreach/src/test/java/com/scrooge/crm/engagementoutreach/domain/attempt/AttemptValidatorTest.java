package com.scrooge.crm.engagementoutreach.domain.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Spec §9 field rules. "Now" is 13 Oct 2026, 14:00 SGT. */
class AttemptValidatorTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final Instant NOW = LocalDateTime.parse("2026-10-13T14:00").atZone(SGT).toInstant();
    private static final LocalDate JOINED = LocalDate.of(2019, 1, 1);
    private static final UUID FD = UUID.randomUUID();

    private final AttemptValidator validator = new AttemptValidator(new LoggingSettings(30, 5, 24, 30, 30),
            new BusinessCalendar(Clock.systemUTC(), SGT));

    private static Campaign campaign(CampaignKind kind, CampaignStatus status, String start, String end) {
        var json = JsonMapper.builder().build();
        return new Campaign(FD, "sg", "Campaign", null, kind, kind == CampaignKind.SALES ? Product.FIXED_DEPOSIT : null,
                status, LocalDate.parse(start), end == null ? null : LocalDate.parse(end), 3,
                json.readTree("{\"all\":[]}"), json.readTree("[]"), BigDecimal.ZERO, "test", NOW);
    }

    private static final Campaign FD_PROMO = campaign(CampaignKind.SALES, CampaignStatus.ACTIVE, "2026-10-01",
            "2026-12-31");

    private static LogAttemptCommand command(Direction direction, Channel channel, Purpose purpose, UUID campaignId,
            Outcome outcome, Instant callbackAt) {
        return new LogAttemptCommand(direction, channel, purpose, campaignId, outcome, callbackAt, null, null, null,
                Set.of());
    }

    private static LogAttemptCommand phoneCall(Outcome outcome) {
        return command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, null, outcome, null);
    }

    private List<FieldViolation> validate(LogAttemptCommand command, Instant occurredAt) {
        return validator.validate(command, occurredAt, NOW, JOINED, null, false);
    }

    @Test
    void aPlainCallNowIsValid() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW)).isEmpty();
    }

    @Test
    void occurredAtMayBeUpToFiveMinutesAheadButNoMore() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.plus(Duration.ofMinutes(5)))).isEmpty();
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.plus(Duration.ofMinutes(6))))
                .containsExactly(new FieldViolation("occurredAt", "Cannot be in the future"));
    }

    @Test
    void occurredAtMayBeUpToThirtyDaysBack() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.minus(Duration.ofDays(30)))).isEmpty();
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.minus(Duration.ofDays(30)).minusSeconds(1)))
                .containsExactly(new FieldViolation("occurredAt", "Can be at most 30 days in the past"));
    }

    @Test
    void occurredAtCannotPrecedeTheRelationship() {
        LocalDate joinedYesterday = LocalDate.of(2026, 10, 12);

        assertThat(validator.validate(phoneCall(Outcome.CONNECTED), NOW.minus(Duration.ofDays(2)), NOW,
                joinedYesterday, null, false))
                .containsExactly(new FieldViolation("occurredAt", "Cannot be before the client relationship started"));
    }

    @Test
    void outcomeMustSuitTheChannelAndDirection() {
        assertThat(validate(command(Direction.OUTBOUND, Channel.BRANCH, Purpose.RELATIONSHIP, null, Outcome.NO_ANSWER,
                null), NOW)).extracting(FieldViolation::field).containsExactly("outcome");
        assertThat(validate(command(Direction.INBOUND, Channel.PHONE, Purpose.SERVICE, null, Outcome.NO_ANSWER, null),
                NOW)).extracting(FieldViolation::field).containsExactly("outcome");
    }

    @Test
    void campaignPurposeNeedsASalesCampaignTheClientIsIn() {
        assertThat(validate(command(Direction.OUTBOUND, Channel.PHONE, Purpose.CAMPAIGN, null, Outcome.CONNECTED,
                null), NOW)).containsExactly(new FieldViolation("campaignId", "A campaign contact needs a campaign"));

        LogAttemptCommand fdCall = command(Direction.OUTBOUND, Channel.PHONE, Purpose.CAMPAIGN, FD, Outcome.CONNECTED,
                null);
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED, FD_PROMO, true)).isEmpty();
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED, null, false))
                .containsExactly(new FieldViolation("campaignId", "Unknown campaign"));
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED, FD_PROMO, false))
                .containsExactly(new FieldViolation("campaignId", "The client is not in this campaign"));
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED,
                campaign(CampaignKind.LIFECYCLE, CampaignStatus.ACTIVE, "2025-01-01", null), true))
                .containsExactly(new FieldViolation("campaignId", "A campaign contact must name a sales campaign"));
    }

    @Test
    void relationshipPurposeMayNameOnlyALifecycleCampaign() {
        LogAttemptCommand check = command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, FD,
                Outcome.CONNECTED, null);

        assertThat(validator.validate(check, NOW, NOW, JOINED,
                campaign(CampaignKind.LIFECYCLE, CampaignStatus.ACTIVE, "2025-01-01", null), true)).isEmpty();
        assertThat(validator.validate(check, NOW, NOW, JOINED, FD_PROMO, true)).containsExactly(
                new FieldViolation("campaignId", "A relationship contact can only name a lifecycle campaign"));
    }

    @Test
    void serviceContactsNeverBelongToACampaign() {
        assertThat(validate(command(Direction.INBOUND, Channel.BRANCH, Purpose.SERVICE, FD, Outcome.CONNECTED, null),
                NOW)).containsExactly(new FieldViolation("campaignId", "A service contact cannot belong to a campaign"));
    }

    @Test
    void theCampaignMustHaveBeenRunningOnTheDay() {
        LogAttemptCommand fdCall = command(Direction.OUTBOUND, Channel.PHONE, Purpose.CAMPAIGN, FD, Outcome.CONNECTED,
                null);
        FieldViolation notRunning = new FieldViolation("campaignId", "The campaign was not running on that date");

        // Before its start date (30 Sep), paused, ended.
        assertThat(validator.validate(fdCall, NOW.minus(Duration.ofDays(13)), NOW, JOINED, FD_PROMO, true))
                .containsExactly(notRunning);
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED,
                campaign(CampaignKind.SALES, CampaignStatus.PAUSED, "2026-10-01", "2026-12-31"), true))
                .containsExactly(notRunning);
        assertThat(validator.validate(fdCall, NOW, NOW, JOINED,
                campaign(CampaignKind.SALES, CampaignStatus.ACTIVE, "2026-09-01", "2026-10-12"), true))
                .containsExactly(notRunning);
    }

    @Test
    void callbackTimeGoesWithACallbackRequestOnly() {
        Instant tomorrow = NOW.plus(Duration.ofDays(1));

        assertThat(validate(command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, null,
                Outcome.CALLBACK_REQUESTED, tomorrow), NOW)).isEmpty();
        assertThat(validate(phoneCall(Outcome.CALLBACK_REQUESTED), NOW))
                .containsExactly(new FieldViolation("callbackAt", "A callback request needs a callback time"));
        assertThat(validate(command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, null,
                Outcome.CALLBACK_REQUESTED, NOW), NOW))
                .containsExactly(new FieldViolation("callbackAt", "Must be in the future"));
        assertThat(validate(command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, null,
                Outcome.CALLBACK_REQUESTED, NOW.plus(Duration.ofDays(31))), NOW))
                .containsExactly(new FieldViolation("callbackAt", "Can be at most 30 days ahead"));
        assertThat(validate(command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, null,
                Outcome.CONNECTED, tomorrow), NOW))
                .containsExactly(new FieldViolation("callbackAt", "Only a callback request has a callback time"));
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        LogAttemptCommand bad = command(Direction.INBOUND, Channel.PHONE, Purpose.CAMPAIGN, null, Outcome.NO_ANSWER,
                NOW.plus(Duration.ofDays(1)));

        assertThat(validate(bad, NOW.plus(Duration.ofHours(1)))).extracting(FieldViolation::field)
                .containsExactly("occurredAt", "outcome", "campaignId", "callbackAt");
    }
}
