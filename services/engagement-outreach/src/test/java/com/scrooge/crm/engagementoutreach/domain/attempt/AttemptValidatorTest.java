package com.scrooge.crm.engagementoutreach.domain.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The field rules for a log request. "Now" is 13 Oct 2026, 14:00 SGT. */
class AttemptValidatorTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final Instant NOW = LocalDateTime.parse("2026-10-13T14:00").atZone(SGT).toInstant();

    private final AttemptValidator validator = new AttemptValidator(new LoggingSettings(30, 5, 24, 30, 30));

    private static LogAttemptCommand command(Direction direction, Channel channel, Purpose purpose, Outcome outcome,
            Instant callbackAt) {
        return new LogAttemptCommand(direction, channel, purpose, outcome, callbackAt, null, null, null, Set.of());
    }

    private static LogAttemptCommand phoneCall(Outcome outcome) {
        return command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, outcome, null);
    }

    private static LogAttemptCommand callbackRequest(Instant callbackAt) {
        return command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, Outcome.CALLBACK_REQUESTED, callbackAt);
    }

    private List<FieldViolation> validate(LogAttemptCommand command, Instant occurredAt) {
        return validator.validate(command, occurredAt, NOW);
    }

    @Test
    void needsItsSettings() {
        assertThatThrownBy(() -> new AttemptValidator(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aPlainCallNowIsValid() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW)).isEmpty();
    }

    @Test
    void occurredAtMayBeAFewMinutesAheadForClockSkewButNotMore() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.plus(Duration.ofMinutes(5)))).isEmpty();
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.plus(Duration.ofMinutes(6))))
                .containsExactly(new FieldViolation("occurredAt", "Cannot be in the future"));
    }

    @Test
    void occurredAtMayBeAtMostThirtyDaysBack() {
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.minus(Duration.ofDays(30)))).isEmpty();
        assertThat(validate(phoneCall(Outcome.CONNECTED), NOW.minus(Duration.ofDays(30)).minusSeconds(1)))
                .containsExactly(new FieldViolation("occurredAt", "Can be at most 30 days in the past"));
    }

    @Test
    void campaignContactIsNoLongerRecorded() {
        var campaign = command(Direction.OUTBOUND, Channel.PHONE, Purpose.CAMPAIGN, Outcome.CONNECTED, null);

        assertThat(validate(campaign, NOW)).containsExactly(
                new FieldViolation("purpose", "Campaigns are no longer recorded; use RELATIONSHIP or SERVICE"));
    }

    @ParameterizedTest
    @EnumSource(value = Purpose.class, names = {"RELATIONSHIP", "SERVICE"})
    void relationshipAndServiceContactsAreRecorded(Purpose purpose) {
        assertThat(validate(command(Direction.INBOUND, Channel.BRANCH, purpose, Outcome.CONNECTED, null), NOW))
                .isEmpty();
    }

    @Test
    void anImpossibleOutcomeIsReportedOnTheOutcome() {
        var unansweredVisit = command(Direction.OUTBOUND, Channel.BRANCH, Purpose.SERVICE, Outcome.NO_ANSWER, null);

        assertThat(validate(unansweredVisit, NOW))
                .containsExactly(new FieldViolation("outcome", "A branch visit cannot be unanswered"));
    }

    @Test
    void onlyACallbackRequestHasACallbackTime() {
        var call = command(Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP, Outcome.CONNECTED,
                NOW.plus(Duration.ofDays(1)));

        assertThat(validate(call, NOW))
                .containsExactly(new FieldViolation("callbackAt", "Only a callback request has a callback time"));
    }

    @Test
    void aCallbackRequestNeedsAFutureTimeWithinThirtyDays() {
        assertThat(validate(callbackRequest(NOW.plus(Duration.ofDays(1))), NOW)).isEmpty();
        assertThat(validate(callbackRequest(NOW.plus(Duration.ofDays(30))), NOW)).isEmpty();
        assertThat(validate(callbackRequest(null), NOW))
                .containsExactly(new FieldViolation("callbackAt", "A callback request needs a callback time"));
        assertThat(validate(callbackRequest(NOW), NOW))
                .containsExactly(new FieldViolation("callbackAt", "Must be in the future"));
        assertThat(validate(callbackRequest(NOW.plus(Duration.ofDays(30)).plusSeconds(1)), NOW))
                .containsExactly(new FieldViolation("callbackAt", "Can be at most 30 days ahead"));
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        var bad = command(Direction.INBOUND, Channel.PHONE, Purpose.CAMPAIGN, Outcome.NO_ANSWER, NOW);

        assertThat(validate(bad, NOW.plus(Duration.ofHours(1)))).extracting(FieldViolation::field)
                .containsExactly("occurredAt", "purpose", "outcome", "callbackAt");
    }
}
