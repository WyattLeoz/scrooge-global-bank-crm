package com.scrooge.crm.engagementoutreach.domain.membership;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The detail rows the rules and the scorer need for one client (spec §6, bounded inputs): attempts
 * from a look-back window only, plus the contact facts that stand right now.
 */
public interface ClientHistoryPort {

    /**
     * Attempts with {@code from <= occurredAt}, and {@code occurredAt < before} when
     * {@code before} is given, oldest first.
     */
    List<HistoryAttempt> attempts(UUID clientId, Instant from, Instant before);

    /** Suppressions in force, the OPEN callback and the open closure, at {@code now}. */
    ContactState contactState(UUID clientId, Instant now);

    /** Delivery reservations count toward limits without pretending a successful conversation happened. */
    default List<com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt> dispatches(UUID clientId) { return List.of(); }

    /** One attempt, with its campaign's name and product (both null when it had no campaign). */
    record HistoryAttempt(
            UUID attemptId, UUID campaignId, String campaignName, Product campaignProduct, Direction direction,
            Channel channel, Outcome outcome, Instant occurredAt) {
        public HistoryAttempt {
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }

    record ContactState(Set<Channel> suppressedChannels, Instant openCallbackDueAt, Instant openClosureAt) {
        public ContactState {
            suppressedChannels = Set.copyOf(suppressedChannels);
        }
    }
}
