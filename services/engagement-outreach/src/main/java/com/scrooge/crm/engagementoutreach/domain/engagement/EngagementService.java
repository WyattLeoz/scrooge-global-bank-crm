package com.scrooge.crm.engagementoutreach.domain.engagement;

import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Re-derives one client's engagement and updates the cache (ADR 0003). Called after every
 * logged attempt, by the nightly job, and after seed loading, sync and admin close/reopen.
 * A transition is written only when the cached state changes, stamped with the time it was
 * observed.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class EngagementService {

    private final EngagementCalculator calculator;
    private final EngagementFactsPort facts;
    private final ClientEngagementRepository engagements;
    private final EngagementTransitionRepository transitions;
    private final DomainEventPublisher events;

    public EngagementService(EngagementCalculator calculator, EngagementFactsPort facts,
            ClientEngagementRepository engagements, EngagementTransitionRepository transitions,
            DomainEventPublisher events) {
        this.calculator = calculator;
        this.facts = facts;
        this.engagements = engagements;
        this.transitions = transitions;
        this.events = events;
    }

    /**
     * @param triggeredBy a CRM user id, or {@code system:evaluator} / {@code system:demo-seed}
     * @param sourceAttemptId the attempt that caused this refresh, if any
     */
    @Transactional
    public EngagementChange refresh(UUID clientId, Instant now, String triggeredBy, UUID sourceAttemptId) {
        return refresh(clientId, now, triggeredBy, sourceAttemptId, null);
    }

    /**
     * @param reasonOverride the reason to record if the state changes, when the cause is an action
     *     rather than the facts (an admin reopen: {@code ADMIN_REOPENED}); null to use the derived one
     */
    @Transactional
    public EngagementChange refresh(UUID clientId, Instant now, String triggeredBy, UUID sourceAttemptId,
            TransitionReason reasonOverride) {
        EngagementResult result = derive(clientId, now);
        var cached = engagements.findById(clientId);
        if (cached.isEmpty()) {
            engagements.save(ClientEngagement.first(clientId, result, now));
            return new EngagementChange(result, null, null);
        }
        ClientEngagement engagement = cached.get();
        EngagementState previous = engagement.getState();
        EngagementTransition transition = null;
        if (previous != result.state()) {
            transition = transitions.save(new EngagementTransition(UUID.randomUUID(), clientId, previous,
                    result.state(), (reasonOverride == null ? result.reasonCode() : reasonOverride).name(),
                    reasonOverride == null ? result.reasonText() : "Reopened by an admin; " + result.reasonText(),
                    triggeredBy, sourceAttemptId, now));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("transitionId", transition.getTransitionId());
            payload.put("from", previous);
            payload.put("to", result.state());
            payload.put("reasonCode", reasonOverride == null ? result.reasonCode() : reasonOverride);
            payload.put("sourceAttemptId", sourceAttemptId);
            events.publish(EventType.ENGAGEMENT_STATE_CHANGED, clientId, triggeredBy, payload);
        }
        engagement.update(result, now);
        return new EngagementChange(result, previous, transition);
    }

    /** The client's engagement now, from everything recorded. */
    public EngagementResult derive(UUID clientId, Instant now) {
        return derive(clientId, now, null);
    }

    /**
     * The client's engagement as it stood at {@code at}, from only what had happened before it.
     * Used to reconstruct the priority a past attempt was made at.
     */
    public EngagementResult deriveAsOf(UUID clientId, Instant at) {
        return derive(clientId, at, at);
    }

    /**
     * Two passes: the first finds the last activity, which fixes when the client became dormant;
     * the second counts unanswered calls from then. The calculator stays the only place that
     * knows how last activity is decided.
     */
    private EngagementResult derive(UUID clientId, Instant now, Instant asOf) {
        EngagementFactsPort.Activity activity = facts.activity(clientId, asOf)
                .orElseThrow(() -> new IllegalArgumentException("Unknown client " + clientId));
        Instant lastActivity = calculator.derive(facts(activity, 0), now).lastActivityAt();
        int failures = facts.unansweredCallsSince(clientId, calculator.dormantSince(lastActivity), asOf);
        return calculator.derive(facts(activity, failures), now);
    }

    private static EngagementFacts facts(EngagementFactsPort.Activity activity, int failures) {
        return new EngagementFacts(activity.relationshipStart(), activity.lastReachedAt(), activity.lastInboundAt(),
                activity.lastAttemptAt(), failures, activity.lastNotInterestedAt(), activity.openClosure());
    }
}
