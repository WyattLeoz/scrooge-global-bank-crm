package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cancelling a callback (spec §10 {@code DELETE /callbacks/{id}}). */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class CallbackService {

    private final ScheduledCallbackRepository callbacks;
    private final ClientAccessService access;
    private final ClientEngagementRepository engagements;
    private final MembershipService memberships;
    private final BusinessCalendar calendar;

    public CallbackService(ScheduledCallbackRepository callbacks, ClientAccessService access,
            ClientEngagementRepository engagements, MembershipService memberships, BusinessCalendar calendar) {
        this.callbacks = callbacks;
        this.access = access;
        this.engagements = engagements;
        this.memberships = memberships;
        this.calendar = calendar;
    }

    /**
     * Cancels the caller's client's callback. Idempotent: a callback already cancelled or done is
     * left as it is. A callback that is missing or belongs to someone else's client is "not found".
     */
    @Transactional
    public void cancel(String callerId, UUID callbackId) {
        ScheduledCallback callback = callbacks.findById(callbackId)
                .orElseThrow(() -> new CallbackNotFoundException(callbackId));
        try {
            access.requireOwnedForWrite(callerId, callback.getClientId());
        } catch (ClientNotFoundException e) {
            throw new CallbackNotFoundException(callbackId);
        }
        if (callback.getStatus() != CallbackStatus.OPEN) {
            return;
        }
        Instant now = calendar.now();
        engagements.lockForWrite(callback.getClientId());
        callback.cancel(now);
        callbacks.flush();
        // A held client becomes callable again.
        memberships.recomputeForClient(callback.getClientId(), now);
    }
}
