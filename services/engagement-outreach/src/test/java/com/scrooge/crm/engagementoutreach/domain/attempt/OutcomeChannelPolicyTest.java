package com.scrooge.crm.engagementoutreach.domain.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Every cell of the outcome x channel x direction table in spec §4. */
class OutcomeChannelPolicyTest {

    private static final Set<Outcome> NOT_NO_ANSWER = EnumSet.complementOf(EnumSet.of(Outcome.NO_ANSWER));

    @ParameterizedTest
    @EnumSource(Channel.class)
    void everyOutcomeOtherThanNoAnswerIsValidOnEveryChannelAndDirection(Channel channel) {
        for (Outcome outcome : NOT_NO_ANSWER) {
            for (Direction direction : Direction.values()) {
                assertThat(OutcomeChannelPolicy.isValid(direction, channel, outcome))
                        .as("%s %s %s", direction, channel, outcome).isTrue();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Channel.class, names = {"PHONE", "SMS", "EMAIL"})
    void outboundNoAnswerIsValidOnRemoteChannels(Channel channel) {
        assertThat(OutcomeChannelPolicy.isValid(Direction.OUTBOUND, channel, Outcome.NO_ANSWER)).isTrue();
    }

    @Test
    void branchVisitCannotBeUnanswered() {
        assertThat(OutcomeChannelPolicy.violation(Direction.OUTBOUND, Channel.BRANCH, Outcome.NO_ANSWER))
                .hasValue("A branch visit cannot be unanswered");
    }

    @ParameterizedTest
    @EnumSource(Channel.class)
    void inboundContactCannotBeUnanswered(Channel channel) {
        assertThat(OutcomeChannelPolicy.violation(Direction.INBOUND, channel, Outcome.NO_ANSWER))
                .hasValue("An inbound contact cannot be unanswered");
    }

    @Test
    void onlyUnansweredOutboundPhoneCallsCountTowardUnreachable() {
        for (Direction direction : Direction.values()) {
            for (Channel channel : Channel.values()) {
                for (Outcome outcome : Outcome.values()) {
                    boolean expected = direction == Direction.OUTBOUND && channel == Channel.PHONE
                            && outcome == Outcome.NO_ANSWER;
                    assertThat(OutcomeChannelPolicy.countsTowardUnreachable(direction, channel, outcome))
                            .as("%s %s %s", direction, channel, outcome).isEqualTo(expected);
                }
            }
        }
    }
}
