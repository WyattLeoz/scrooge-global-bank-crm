package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.IdempotencyKeyReusedException;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.engagement.TransitionReason;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin closures (spec §10, open question Q5 resolved as "closures only"): an admin closes a
 * client to outreach for DECEASED or ACCOUNT_CLOSED, or reopens a closure with a reason. Agents
 * close with the DO_NOT_CONTACT outcome instead. Admins name a client by id only and get no
 * client data back.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class ClosureAdminService {

    /** What admins may close for. DO_NOT_CONTACT comes from the client via an agent; CLIENT_DELETED from sync. */
    private static final Set<ClosureReason> ADMIN_REASONS = Set.of(ClosureReason.DECEASED, ClosureReason.ACCOUNT_CLOSED);
    private static final int MAX_REOPEN_REASON = 500;

    private final ClientProfileSnapshotRepository snapshots;
    private final ClientClosureRepository closures;
    private final ScheduledCallbackRepository callbacks;
    private final ClientEngagementRepository engagements;
    private final EngagementService engagementService;
    private final MembershipService memberships;
    private final DomainEventPublisher events;
    private final BusinessCalendar calendar;

    public ClosureAdminService(ClientProfileSnapshotRepository snapshots, ClientClosureRepository closures,
            ScheduledCallbackRepository callbacks, ClientEngagementRepository engagements,
            EngagementService engagementService, MembershipService memberships, DomainEventPublisher events,
            BusinessCalendar calendar) {
        this.snapshots = snapshots;
        this.closures = closures;
        this.callbacks = callbacks;
        this.engagements = engagements;
        this.engagementService = engagementService;
        this.memberships = memberships;
        this.events = events;
        this.calendar = calendar;
    }

    /** @param replayed true when the Idempotency-Key had already created this closure */
    public record Result(ClientClosure closure, boolean replayed) {
    }

    /**
     * Closes the client from now on: they leave every list at once, and any open callback is
     * cancelled. The closure id comes from the caller and their Idempotency-Key, so a retry
     * returns the closure it already made.
     */
    @Transactional
    public Result close(String callerId, UUID clientId, ClosureReason reason, String idempotencyKey) {
        UUID closureId = UUID.nameUUIDFromBytes(("closure:" + callerId + ":" + idempotencyKey)
                .getBytes(StandardCharsets.UTF_8));
        var existing = closures.findById(closureId);
        if (existing.isPresent()) {
            if (!existing.get().getClientId().equals(clientId)) {
                throw new IdempotencyKeyReusedException();
            }
            return new Result(existing.get(), true);
        }
        if (!ADMIN_REASONS.contains(reason)) {
            throw new AdminValidationException("reason", "Admins close for DECEASED or ACCOUNT_CLOSED only");
        }
        requireClient(clientId);
        Instant now = calendar.now();
        lock(clientId, callerId, now);
        if (closures.findByClientIdAndReopenedAtIsNull(clientId).isPresent()) {
            throw new AlreadyClosedException();
        }
        ClientClosure closure = closures.saveAndFlush(new ClientClosure(closureId, clientId, reason, callerId, now, null));
        callbacks.findByClientIdAndStatus(clientId, CallbackStatus.OPEN).ifPresent(callback -> callback.cancel(now));
        callbacks.flush();
        engagementService.refresh(clientId, now, callerId, null);
        engagements.flush();
        memberships.recomputeForClient(clientId, now);
        events.publish(EventType.CLIENT_OUTREACH_CLOSED, clientId, callerId, Map.of(
                "closureId", closureId, "reason", reason, "closedAt", now));
        return new Result(closure, false);
    }

    /**
     * Lifts a closure; the client's engagement is re-derived from their history and recorded as
     * ADMIN_REOPENED. Reopening a DO_NOT_CONTACT closure needs the reason to reference the
     * client's consent. Reopening an already reopened closure changes nothing.
     */
    @Transactional
    public Result reopen(String callerId, UUID clientId, UUID closureId, String reopenReason) {
        ClientClosure closure = closures.findById(closureId)
                .filter(c -> c.getClientId().equals(clientId))
                .orElseThrow(ClosureNotFoundException::new);
        if (!closure.isOpen()) {
            return new Result(closure, true);
        }
        String reason = reopenReason == null ? "" : reopenReason.strip();
        if (reason.isEmpty() || reason.length() > MAX_REOPEN_REASON) {
            throw new AdminValidationException("reason", "A reason of 1 to " + MAX_REOPEN_REASON + " characters is required");
        }
        if (closure.getReason() == ClosureReason.DO_NOT_CONTACT
                && !reason.toLowerCase(Locale.ENGLISH).contains("consent")) {
            throw new AdminValidationException("reason",
                    "Reopening a do-not-contact closure must reference the client's consent");
        }
        Instant now = calendar.now();
        lock(clientId, callerId, now);
        closure.reopen(callerId, now, reason);
        closures.flush();
        engagementService.refresh(clientId, now, callerId, null, TransitionReason.ADMIN_REOPENED);
        engagements.flush();
        memberships.recomputeForClient(clientId, now);
        // The free-text reason stays in the database; the event carries codes only.
        events.publish(EventType.CLIENT_OUTREACH_REOPENED, clientId, callerId, Map.of(
                "closureId", closureId, "closureReason", closure.getReason(), "reopenedAt", now));
        return new Result(closure, false);
    }

    private void requireClient(UUID clientId) {
        if (!snapshots.existsById(clientId)) {
            throw new ClientNotFoundException(clientId);
        }
    }

    private void lock(UUID clientId, String callerId, Instant now) {
        if (engagements.lockForWrite(clientId).isEmpty()) {
            engagementService.refresh(clientId, now, callerId, null);
            engagements.flush();
            engagements.lockForWrite(clientId).orElseThrow();
        }
    }
}
