package com.scrooge.crm.engagementoutreach.domain.membership;

import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.client.VerificationStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientHistoryPort.ContactState;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientHistoryPort.HistoryAttempt;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Loads everything the rules and the scorer need about one client, once. Shared by the
 * membership engine and the client profile, so both judge the client from the same inputs.
 * Reads are bounded (spec §6): attempts from the look-back window only.
 */
@Component
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class ClientContextLoader {

    private final ClientProfileSnapshotRepository snapshots;
    private final ClientEngagementRepository engagements;
    private final EngagementService engagementService;
    private final ClientHistoryPort history;
    private final ScoringSettings weights;
    private final BusinessCalendar calendar;

    public ClientContextLoader(ClientProfileSnapshotRepository snapshots, ClientEngagementRepository engagements,
            EngagementService engagementService, ClientHistoryPort history, ScoringSettings weights,
            BusinessCalendar calendar) {
        this.snapshots = snapshots;
        this.engagements = engagements;
        this.engagementService = engagementService;
        this.history = history;
        this.weights = weights;
        this.calendar = calendar;
    }

    /** The client as they stand now, from the cached engagement (callers refresh it first). */
    public ClientContext load(UUID clientId, Instant now) {
        ClientProfileSnapshot snapshot = snapshots.findById(clientId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown client " + clientId));
        EngagementResult engagement = engagements.findById(clientId)
                .map(ClientEngagement::asResult)
                .orElseGet(() -> engagementService.derive(clientId, now));
        List<HistoryAttempt> attempts = history.attempts(clientId, lookBackStart(now), null);
        ContactState state = history.contactState(clientId, now);
        ContactContext context = new ContactContext(engagement, state.openClosureAt(), activeAndVerified(snapshot),
                state.suppressedChannels(), state.openCallbackDueAt(), java.util.stream.Stream.concat(attempts.stream()
                        .filter(a -> a.direction() == Direction.OUTBOUND)
                        .map(a -> new OutboundAttempt(a.occurredAt(), a.campaignId())),
                        java.util.Optional.ofNullable(history.dispatches(clientId)).orElse(List.of()).stream()).toList());
        ClientAttributes attributes = ClientAttributes.of(snapshot, engagement, convertedProducts(attempts),
                calendar, now);
        return new ClientContext(snapshot, engagement, attempts, context, attributes);
    }

    /** Attempts made before {@code at}, from the look-back window ending there. */
    public List<HistoryAttempt> attemptsBefore(UUID clientId, Instant at) {
        return history.attempts(clientId, lookBackStart(at), at);
    }

    /**
     * Start of the detail window: the longest look-back of any rule or factor (prior conversion,
     * 24 months by default), so loading cost does not grow with a client's age.
     */
    Instant lookBackStart(Instant now) {
        int months = Math.max(weights.priorConversion().withinMonths(), weights.responsiveness().lookbackMonths());
        return calendar.startOf(calendar.dateOf(now).minusMonths(months));
    }

    /** Products of the campaigns the client CONVERTED in. */
    public static Set<Product> convertedProducts(List<HistoryAttempt> attempts) {
        Set<Product> products = EnumSet.noneOf(Product.class);
        attempts.stream()
                .filter(a -> a.outcome() == Outcome.CONVERTED && a.campaignProduct() != null)
                .forEach(a -> products.add(a.campaignProduct()));
        return products;
    }

    static boolean activeAndVerified(ClientProfileSnapshot snapshot) {
        return snapshot.getClientLifecycle() == ClientLifecycle.ACTIVE
                && snapshot.getVerificationStatus() == VerificationStatus.APPROVED;
    }

    /** One client's inputs, loaded once and shared by every campaign evaluated for them. */
    public record ClientContext(ClientProfileSnapshot snapshot, EngagementResult engagement,
            List<HistoryAttempt> attempts, ContactContext context, ClientAttributes attributes) {
    }
}
