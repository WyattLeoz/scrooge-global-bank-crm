package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Logs one contact attempt. Client Management decides first whether the caller may record
 * outreach for the client, outside any transaction. Then everything happens in one transaction,
 * serialised per client by {@link ClientLockPort}: idempotency, validation, contact rules, the
 * insert, callback and closure side effects and the outbox events. Nothing is written if any
 * step refuses.
 */
@Service
public class AttemptLoggingService {

    /** How often agents tried to contact a closed client outbound: a compliance signal. */
    public static final String BLOCKED_METRIC = "outreach.closed_contact_blocked";

    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    private final ClientAccessService access;
    private final ClientLockPort locks;
    private final ContactAttemptRepository attempts;
    private final AttemptLogResponseRepository responses;
    private final ScheduledCallbackRepository callbacks;
    private final ClientClosureRepository closures;
    private final ContactRules rules;
    private final RuleSettings ruleSettings;
    private final AttemptValidator validator;
    private final LoggingSettings logging;
    private final BusinessCalendar calendar;
    private final OutreachEntity entity;
    private final DomainEventPublisher events;
    private final TransactionTemplate transaction;
    private final MeterRegistry meters;

    public AttemptLoggingService(ClientAccessService access, ClientLockPort locks, ContactAttemptRepository attempts,
            AttemptLogResponseRepository responses, ScheduledCallbackRepository callbacks,
            ClientClosureRepository closures, ContactRules rules, RuleSettings ruleSettings, LoggingSettings logging,
            BusinessCalendar calendar, OutreachEntity entity, DomainEventPublisher events,
            TransactionTemplate transaction, MeterRegistry meters) {
        this.access = access;
        this.locks = locks;
        this.attempts = attempts;
        this.responses = responses;
        this.callbacks = callbacks;
        this.closures = closures;
        this.rules = rules;
        this.ruleSettings = ruleSettings;
        this.validator = new AttemptValidator(logging);
        this.logging = logging;
        this.calendar = calendar;
        this.entity = entity;
        this.events = events;
        this.transaction = transaction;
        this.meters = meters;
    }

    /** @param replayed true when an earlier request with the same Idempotency-Key is being returned (200, not 201) */
    public record Logged(LogAttemptResult result, boolean replayed) {
    }

    public Logged log(String callerId, UUID clientId, LogAttemptCommand command, String idempotencyKey) {
        access.require(callerId, clientId, ClientAction.RECORD_OUTREACH);
        return transaction.execute(status -> record(callerId, clientId, command, idempotencyKey));
    }

    private Logged record(String callerId, UUID clientId, LogAttemptCommand command, String idempotencyKey) {
        // Concurrent logs for this client queue here, so each sees what the previous one committed.
        locks.lockForWrite(clientId);
        Instant now = calendar.now();
        String legalEntity = entity.entity();

        // A retry of a request that already succeeded gets the same answer.
        Optional<ContactAttempt> previous = attempts.findByRecordedByAndIdempotencyKey(callerId, idempotencyKey);
        if (previous.isPresent()) {
            if (!previous.get().getClientId().equals(clientId)) {
                throw new IdempotencyKeyReusedException();
            }
            return new Logged(responses.findById(previous.get().getAttemptId()).orElseThrow().getResponse(), true);
        }
        if (attempts.countRecordedSince(callerId, now.minus(Duration.ofMinutes(1)), legalEntity)
                >= logging.rateLimitPerMinute()) {
            throw new RateLimitExceededException(logging.rateLimitPerMinute());
        }

        // Does the request make sense? May this contact happen?
        Instant occurredAt = command.occurredAt() == null ? now : command.occurredAt();
        List<FieldViolation> invalid = validator.validate(command, occurredAt, now);
        if (!invalid.isEmpty()) {
            throw new AttemptValidationException(invalid);
        }
        ContactContext context = contactContext(clientId, legalEntity, now);
        List<RuleViolation> violations = rules.checkLog(context, command.direction(), occurredAt, now);
        if (violations.stream().anyMatch(RuleViolation::hard)) {
            meters.counter(BLOCKED_METRIC).increment();
            throw new ContactHardBlockException(violations);
        }
        if (violations.stream().anyMatch(v -> !command.acknowledgedViolations().contains(v.code()))) {
            throw new ContactRuleViolationException(violations);
        }

        ContactAttempt attempt = attempts.saveAndFlush(new ContactAttempt(UUID.randomUUID(), clientId, legalEntity,
                callerId, command.direction(), command.channel(), command.purpose(), command.outcome(),
                command.durationSec(), command.notes(), command.callbackAt(), occurredAt, now, callerId,
                violations.stream().map(v -> v.code().name()).toList(), idempotencyKey, AttemptSource.AGENT));
        SideEffects effects = applySideEffects(attempt, legalEntity, now);
        recordDomainEvents(attempt, violations, effects.closure());

        // The answer, stored so a retry gets exactly the same body.
        Instant cooldownUntil = command.outcome() == Outcome.NOT_INTERESTED
                ? rules.cooldownUntil(latest(context.lastNotInterestedAt(), occurredAt))
                : null;
        LogAttemptResult result = new LogAttemptResult(clientId, view(attempt), new LogAttemptResult.Effects(
                effects.callback(), effects.resolvedCallbackId(), effects.closure(), cooldownUntil,
                warnings(occurredAt, now, violations)), summary(command, effects.closure() != null));
        responses.save(new AttemptLogResponse(attempt.getAttemptId(), result, now));
        return new Logged(result, false);
    }

    /**
     * Everything the rules need, from Outreach's own rows in this legal entity. The rolling window
     * is at least a day long, so it always covers today too.
     */
    private ContactContext contactContext(UUID clientId, String legalEntity, Instant now) {
        Instant since = now.minus(Duration.ofDays(ruleSettings.rollingWindowDays()));
        return new ContactContext(
                closures.findOpen(clientId, legalEntity).map(ClientClosure::getClosedAt).orElse(null),
                callbacks.findOpen(clientId, legalEntity).map(ScheduledCallback::getDueAt).orElse(null),
                attempts.lastOccurredAt(clientId, Outcome.NOT_INTERESTED, legalEntity),
                attempts.occurredSince(clientId, Direction.OUTBOUND, since, legalEntity));
    }

    private record SideEffects(LogAttemptResult.Callback callback, UUID resolvedCallbackId,
            LogAttemptResult.Closure closure) {
    }

    /**
     * A callback request replaces any open callback and is booked to the caller. Any other
     * attempt made at or after the open callback was requested completes it. DO_NOT_CONTACT
     * closes the client from the moment of the contact. A closed client walking in does not
     * reopen them.
     */
    private SideEffects applySideEffects(ContactAttempt attempt, String legalEntity, Instant now) {
        UUID clientId = attempt.getClientId();
        Optional<ScheduledCallback> open = callbacks.findOpen(clientId, legalEntity);
        UUID resolved = null;
        LogAttemptResult.Callback created = null;
        if (attempt.getOutcome() == Outcome.CALLBACK_REQUESTED) {
            if (open.isPresent()) {
                open.get().cancel(now);
                resolved = open.get().getCallbackId();
                // Flush the cancel first: at most one OPEN callback per client (uq_callback_one_open).
                callbacks.flush();
            }
            ScheduledCallback callback = callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), clientId,
                    legalEntity, attempt.getAgentId(), attempt.getCallbackAt(), attempt.getAttemptId()));
            created = new LogAttemptResult.Callback(callback.getCallbackId(), callback.getDueAt());
        } else if (open.isPresent() && !attempt.getOccurredAt().isBefore(requestedAt(open.get()))) {
            open.get().complete(attempt.getAttemptId(), now);
            resolved = open.get().getCallbackId();
            callbacks.flush();
        }

        LogAttemptResult.Closure closure = null;
        if (attempt.getOutcome() == Outcome.DO_NOT_CONTACT && closures.findOpen(clientId, legalEntity).isEmpty()) {
            ClientClosure saved = closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId, legalEntity,
                    ClosureReason.DO_NOT_CONTACT, attempt.getAgentId(), attempt.getOccurredAt(),
                    attempt.getAttemptId()));
            closure = new LogAttemptResult.Closure(saved.getClosureId(), saved.getReason());
        }
        return new SideEffects(created, resolved, closure);
    }

    /** When the callback was asked for: the time of the attempt that requested it. */
    private Instant requestedAt(ScheduledCallback callback) {
        return attempts.findById(callback.getSourceAttemptId()).map(ContactAttempt::getOccurredAt).orElse(Instant.MIN);
    }

    /** This write's outbox events, in its transaction. Metadata only: notes are never part of a payload. */
    private void recordDomainEvents(ContactAttempt attempt, List<RuleViolation> overridden,
            LogAttemptResult.Closure closure) {
        UUID clientId = attempt.getClientId();
        String actor = attempt.getRecordedBy();
        Map<String, Object> logged = new LinkedHashMap<>();
        logged.put("attemptId", attempt.getAttemptId());
        logged.put("direction", attempt.getDirection());
        logged.put("channel", attempt.getChannel());
        logged.put("purpose", attempt.getPurpose());
        logged.put("outcome", attempt.getOutcome());
        logged.put("occurredAt", attempt.getOccurredAt());
        logged.put("recordedAt", attempt.getRecordedAt());
        logged.put("backdated", view(attempt).backdated());
        events.publish(EventType.ATTEMPT_LOGGED, clientId, actor, logged);
        if (!overridden.isEmpty()) {
            events.publish(EventType.CONTACT_RULE_OVERRIDDEN, clientId, actor, Map.of(
                    "attemptId", attempt.getAttemptId(),
                    "violationCodes", overridden.stream().map(v -> v.code().name()).toList()));
        }
        if (closure != null) {
            events.publish(EventType.CLIENT_OUTREACH_CLOSED, clientId, actor, Map.of(
                    "closureId", closure.closureId(),
                    "reason", closure.reason(),
                    "closedAt", attempt.getOccurredAt(),
                    "sourceAttemptId", attempt.getAttemptId()));
        }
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

    /** One toast-ready line with no client name, e.g. "Recorded a phone call: connected." */
    private String summary(LogAttemptCommand command, boolean closed) {
        String recorded = "Recorded " + contact(command.direction(), command.channel()) + ": "
                + command.outcome().name().replace('_', ' ').toLowerCase(Locale.ENGLISH);
        if (command.outcome() == Outcome.CALLBACK_REQUESTED) {
            return recorded + " for " + DAY_TIME.format(command.callbackAt().atZone(calendar.zone())) + ".";
        }
        return closed ? recorded + ". Outreach to this client is now closed." : recorded + ".";
    }

    private static String contact(Direction direction, Channel channel) {
        boolean inbound = direction == Direction.INBOUND;
        return switch (channel) {
            case PHONE -> inbound ? "a call from the client" : "a phone call";
            case SMS -> inbound ? "a text message from the client" : "a text message";
            case EMAIL -> inbound ? "an email from the client" : "an email";
            case BRANCH -> inbound ? "a branch visit" : "a meeting at the branch";
        };
    }

    private static Instant latest(Instant earlier, Instant occurredAt) {
        return earlier == null || occurredAt.isAfter(earlier) ? occurredAt : earlier;
    }

    private static AttemptView view(ContactAttempt a) {
        return new AttemptView(a.getAttemptId(), a.getOccurredAt(), a.getRecordedAt(), a.getAgentId(),
                a.getDirection(), a.getChannel(), a.getPurpose(), a.getOutcome(), a.getDurationSec(), a.getNotes(),
                a.getCallbackAt(), a.getRuleOverrideCodes());
    }
}
