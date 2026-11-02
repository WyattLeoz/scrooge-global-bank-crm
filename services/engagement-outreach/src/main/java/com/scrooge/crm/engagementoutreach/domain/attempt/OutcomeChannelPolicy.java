package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.Optional;

/**
 * Which outcome, channel and direction combinations can be logged. NO_ANSWER is impossible in a
 * branch (the client is standing there) and for INBOUND contact (the client started it). Every
 * other combination is valid.
 */
public final class OutcomeChannelPolicy {

    private OutcomeChannelPolicy() {
    }

    /** Empty when valid; otherwise a short reason, suitable for a 422 field message. */
    public static Optional<String> violation(Direction direction, Channel channel, Outcome outcome) {
        if (outcome != Outcome.NO_ANSWER) {
            return Optional.empty();
        }
        if (direction == Direction.INBOUND) {
            return Optional.of("An inbound contact cannot be unanswered");
        }
        if (channel == Channel.BRANCH) {
            return Optional.of("A branch visit cannot be unanswered");
        }
        return Optional.empty();
    }

    public static boolean isValid(Direction direction, Channel channel, Outcome outcome) {
        return violation(direction, channel, outcome).isEmpty();
    }
}
