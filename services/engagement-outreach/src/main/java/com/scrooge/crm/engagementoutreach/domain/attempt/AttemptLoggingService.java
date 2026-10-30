package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembershipRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementChange;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryQueryPort;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader.ClientContext;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientHistoryPort.HistoryAttempt;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipChange;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.CampaignFacts;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleCode;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStatsService;
import io.micrometer.core.instrument.MeterRegistry;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Logs one contact attempt (spec §9, §20.3). Everything happens in one transaction, serialised
 * per client by a row lock: idempotency, validation, contact rules, the insert, callback and
 * closure side effects, the engagement refresh and the membership recompute. Nothing is
 * written if any step refuses.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class AttemptLoggingService {

    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    private final ClientAccessService access;
    private final ClientEngagementRepository engagements;
    private final EngagementService engagementService;
    private final ContactAttemptRepository attempts;
    private final AttemptLogResponseRepository responses;
    private final CampaignRepository campaigns;
    private final CampaignMembershipRepository memberships;
    private final ScheduledCallbackRepository callbacks;
    private final ClientClosureRepository closures;
    private final ClientContextLoader contexts;
    private final ContactRules rules;
    private final AttemptValidator validator;
    private final MembershipService membershipService;
    private final ClientHistoryQueryPort history;
    private final LoggingSettings logging;
    private final BusinessCalendar calendar;
    private final DomainEventPublisher events;
    private final MeterRegistry meters;

    public AttemptLoggingService(ClientAccessService access, ClientEngagementRepository engagements,
            EngagementService engagementService, ContactAttemptRepository attempts,
            AttemptLogResponseRepository responses, CampaignRepository campaigns,
            CampaignMembershipRepository memberships, ScheduledCallbackRepository callbacks,
            ClientClosureRepository closures, ClientContextLoader contexts, ContactRules rules,
            MembershipService membershipService, ClientHistoryQueryPort history, LoggingSettings logging,
            BusinessCalendar calendar, DomainEventPublisher events, MeterRegistry meters) {
        this.access = access;
        this.engagements = engagements;
        this.engagementService = engagementService;
        this.attempts = attempts;
        this.responses = responses;
        this.campaigns = campaigns;
        this.memberships = memberships;
        this.callbacks = callbacks;
        this.closures = closures;
        this.contexts = contexts;
        this.rules = rules;
        this.validator = new AttemptValidator(logging, calendar);
        this.membershipService = membershipService;
        this.history = history;
        this.logging = logging;
        this.calendar = calendar;
        this.events = events;
        this.meters = meters;
    }

    /** @param replayed true when an earlier request with the same Idempotency-Key is being returned (200, not 201) */
    public record Logged(LogAttemptResult result, boolean replayed) {
    }

    @Transactional
    public Logged log(String callerId, UUID clientId, LogAttemptCommand command, String idempotencyKey) {
        // 1. Ownership. 2. The per-client lock: concurrent logs for one client queue here.
        ClientProfileSnapshot client = access.requireOwnedForWrite(callerId, clientId);
        Instant now = calendar.now();
        lock(clientId, callerId, now);

        // 3. A retry of a request that already succeeded gets the same answer.
        Optional<ContactAttempt> previous = attempts.findByRecordedByAndIdempotencyKey(callerId, idempotencyKey);
        if (previous.isPresent()) {
            if (!previous.get().getClientId().equals(clientId)) {
                throw new IdempotencyKeyReusedException();
            }
            return new Logged(responses.findById(previous.get().getAttemptId()).orElseThrow().getResponse(), true);
        }
        if (attempts.countByRecordedByAndRecordedAtAfter(callerId, now.minus(Duration.ofMinutes(1)))
                >= logging.rateLimitPerMinute()) {
            throw new RateLimitExceededException(logging.rateLimitPerMinute());
        }

        // 4. Does the request make sense? 5. May this contact happen?
        Instant occurredAt = command.occurredAt() == null ? now : command.occurredAt();
        Campaign campaign = command.campaignId() == null ? null : campaigns.findById(command.campaignId()).orElse(null);
        Optional<CampaignMembership> membership = campaign == null
                ? Optional.empty()
                : memberships.findById(new CampaignMembership.Id(campaign.getCampaignId(), clientId));
        List<FieldViolation> invalid = validator.validate(command, occurredAt, now, client.getRelationshipStart(),
                campaign, membership.isPresent());
        if (!invalid.isEmpty()) {
            throw new AttemptValidationException(invalid);
        }
        ClientContext context = contexts.load(clientId, now);
        List<RuleViolation> violations = rules.checkLog(context.context(),
                campaign == null ? null : campaignFacts(context, campaign), command.channel(), command.direction(),
                occurredAt, now);
        List<RuleViolation> hard = violations.stream().filter(RuleViolation::hard).toList();
        if (!hard.isEmpty()) {
            if (hard.stream().anyMatch(v -> v.code() == RuleCode.CLOSED)) {
                // Spec §14 blockedClosedContacts: how often agents tried to contact a closed client.
                meters.counter(CampaignStatsService.BLOCKED_METRIC, "campaign",
                        campaign == null ? "none" : campaign.getCampaignId().toString()).increment();
            }
            throw new ContactHardBlockException(hard);
        }
        if (violations.stream().anyMatch(v -> !command.acknowledgedViolations().contains(v.code()))) {
            throw new ContactRuleViolationException(violations);
        }

        // 6. The attempt, with the priority the client had in this campaign at the time of logging.
        UUID attemptId = UUID.randomUUID();
        attempts.saveAndFlush(new ContactAttempt(attemptId, clientId, callerId, command.campaignId(),
                command.direction(), command.channel(), command.purpose(), command.outcome(), command.durationSec(),
                command.notes(), command.callbackAt(), occurredAt, now, callerId,
                membership.map(CampaignMembership::getPriorityScore).orElse(null),
                membership.map(m -> m.getPriorityTier() == null ? null : m.getPriorityTier().name()).orElse(null),
                violations.stream().map(v -> v.code().name()).toList(), idempotencyKey, AttemptSource.AGENT));

        // 7. Side effects. 8. Engagement. 9. Memberships.
        SideEffects effects = applySideEffects(clientId, callerId, attemptId, command, occurredAt, now);
        EngagementChange change = engagementService.refresh(clientId, now, callerId, attemptId);
        engagements.flush();
        List<MembershipChange> membershipChanges = membershipService.recomputeForClient(clientId, now);

        recordDomainEvents(clientId, callerId, attemptId, command, occurredAt, now, violations, effects.closure());

        // 10. The answer, stored so a retry gets exactly the same body.
        AttemptView attempt = history.attempt(clientId, attemptId);
        LogAttemptResult result = new LogAttemptResult(clientId, attempt, new LogAttemptResult.Effects(
                change.changed() ? new LogAttemptResult.StateChange(change.previous(), change.result().state(),
                        change.result().reasonCode().name(), change.result().reasonText()) : null,
                effects.callback(), effects.resolvedCallbackId(), effects.closure(),
                command.outcome() == Outcome.NOT_INTERESTED ? change.result().cooldownUntil() : null,
                membershipChanges, warnings(occurredAt, now, violations)),
                summary(client.getDisplayName(), command, change, campaign));
        responses.save(new AttemptLogResponse(attemptId, result, now));
        return new Logged(result, false);
    }

    /**
     * The single place where this write's domain events are recorded, in this transaction
     * (outbox, spec §12.1). The state change, if any, was published by
     * {@link EngagementService#refresh}. Notes are never part of a payload.
     */
    private void recordDomainEvents(UUID clientId, String callerId, UUID attemptId, LogAttemptCommand command,
            Instant occurredAt, Instant now, List<RuleViolation> overridden, LogAttemptResult.Closure closure) {
        Map<String, Object> attempt = new LinkedHashMap<>();
        attempt.put("attemptId", attemptId);
        attempt.put("direction", command.direction());
        attempt.put("channel", command.channel());
        attempt.put("purpose", command.purpose());
        attempt.put("campaignId", command.campaignId());
        attempt.put("outcome", command.outcome());
        attempt.put("occurredAt", occurredAt);
        attempt.put("recordedAt", now);
        attempt.put("backdated", Duration.between(occurredAt, now).compareTo(AttemptView.BACKDATED_AFTER) > 0);
        events.publish(EventType.ATTEMPT_LOGGED, clientId, callerId, attempt);
        if (!overridden.isEmpty()) {
            events.publish(EventType.CONTACT_RULE_OVERRIDDEN, clientId, callerId, Map.of(
                    "attemptId", attemptId,
                    "violationCodes", overridden.stream().map(v -> v.code().name()).toList()));
        }
        if (closure != null) {
            events.publish(EventType.CLIENT_OUTREACH_CLOSED, clientId, callerId, Map.of(
                    "closureId", closure.closureId(),
                    "reason", closure.reason(),
                    "closedAt", occurredAt,
                    "sourceAttemptId", attemptId));
        }
    }

    private void lock(UUID clientId, String callerId, Instant now) {
        if (engagements.lockForWrite(clientId).isEmpty()) {
            // A client never evaluated yet: create its engagement row, then lock it.
            engagementService.refresh(clientId, now, callerId, null);
            engagements.flush();
            engagements.lockForWrite(clientId).orElseThrow();
        }
    }

    private static CampaignFacts campaignFacts(ClientContext context, Campaign campaign) {
        List<HistoryAttempt> inCampaign = context.attempts().stream()
                .filter(a -> campaign.getCampaignId().equals(a.campaignId()))
                .toList();
        return new CampaignFacts(campaign.getCampaignId(), campaign.getAttemptCap(),
                (int) context.context().recentOutbound().stream().filter(a -> campaign.getCampaignId().equals(a.campaignId())).count(),
                inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.CONVERTED),
                inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.NOT_INTERESTED),
                true);
    }

    private record SideEffects(LogAttemptResult.Callback callback, UUID resolvedCallbackId,
            LogAttemptResult.Closure closure) {
    }

    /**
     * Spec §9 step 6. A callback request replaces any open callback. Any other attempt made at
     * or after the open callback was requested completes it. DO_NOT_CONTACT closes the client
     * from the moment of the contact. A closed client walking in does not reopen them.
     */
    private SideEffects applySideEffects(UUID clientId, String callerId, UUID attemptId, LogAttemptCommand command,
            Instant occurredAt, Instant now) {
        Optional<ScheduledCallback> open = callbacks.findByClientIdAndStatus(clientId, CallbackStatus.OPEN);
        UUID resolved = null;
        LogAttemptResult.Callback created = null;
        if (command.outcome() == Outcome.CALLBACK_REQUESTED) {
            if (open.isPresent()) {
                open.get().cancel(now);
                resolved = open.get().getCallbackId();
                // Flush the cancel first: at most one OPEN callback per client (uq_callback_one_open).
                callbacks.flush();
            }
            ScheduledCallback callback = callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), clientId,
                    callerId, command.campaignId(), command.callbackAt(), attemptId, CallbackStatus.OPEN));
            created = new LogAttemptResult.Callback(callback.getCallbackId(), callback.getDueAt());
        } else if (open.isPresent() && !occurredAt.isBefore(requestedAt(open.get()))) {
            open.get().complete(attemptId, now);
            resolved = open.get().getCallbackId();
            callbacks.flush();
        }

        LogAttemptResult.Closure closure = null;
        if (command.outcome() == Outcome.DO_NOT_CONTACT && closures.findByClientIdAndReopenedAtIsNull(clientId).isEmpty()) {
            ClientClosure saved = closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId,
                    ClosureReason.DO_NOT_CONTACT, callerId, occurredAt, attemptId));
            closure = new LogAttemptResult.Closure(saved.getClosureId(), saved.getReason());
        }
        return new SideEffects(created, resolved, closure);
    }

    /** When the callback was asked for: the time of the attempt that requested it. */
    private Instant requestedAt(ScheduledCallback callback) {
        return attempts.findById(callback.getSourceAttemptId()).map(ContactAttempt::getOccurredAt).orElse(Instant.MIN);
    }

    private List<String> warnings(Instant occurredAt, Instant now, List<RuleViolation> acknowledged) {
        List<String> warnings = new ArrayList<>();
        if (occurredAt.isBefore(now.minus(Duration.ofHours(logging.backdatedLimitSkipHours())))) {
            warnings.add("Logged more than " + logging.backdatedLimitSkipHours()
                    + " hours after it happened: contact limits were not checked");
        }
        if (!acknowledged.isEmpty()) {
            warnings.add("Logged despite: " + String.join(", ", acknowledged.stream()
                    .map(v -> v.code().name()).toList()));
        }
        return warnings;
    }

    /** One toast-ready line, e.g. "Rajesh Kumar moved Dormant → Unreachable and was removed from all queues". */
    private String summary(String name, LogAttemptCommand command, EngagementChange change, Campaign campaign) {
        if (change.changed()) {
            EngagementState to = change.result().state();
            String moved = name + " moved " + label(change.previous().name()) + " → " + label(to.name());
            return to == EngagementState.UNREACHABLE || to == EngagementState.CLOSED
                    ? moved + " and was removed from all queues"
                    : moved;
        }
        if (command.outcome() == Outcome.CONVERTED && campaign != null) {
            return name + " converted in " + campaign.getName();
        }
        if (command.outcome() == Outcome.CALLBACK_REQUESTED) {
            return "Callback with " + name + " scheduled for "
                    + DAY_TIME.format(command.callbackAt().atZone(calendar.zone()));
        }
        return label(command.outcome().name()) + " logged for " + name;
    }

    /** NO_ANSWER -> "No answer". */
    private static String label(String constant) {
        String words = constant.replace('_', ' ').toLowerCase(Locale.ENGLISH);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}
