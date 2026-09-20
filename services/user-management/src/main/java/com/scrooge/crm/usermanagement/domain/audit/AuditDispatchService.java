package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Moves one batch of audit events from the delivery journal to the final audit store.
 *
 * <p>Deliberately <b>not transactional</b>. It orchestrates three kinds of short transaction in
 * {@link AuditOutboxClaimService} - recover, claim, settle - and makes every final-store call
 * between them with no transaction open, so a slow store cannot pin database connections.
 *
 * <p>The spec's crash windows follow from that shape. A crash after claiming but before
 * delivery leaves the record CLAIMED, and the next dispatcher recovers it once the claim goes
 * stale. A crash after the store accepted the event but before settlement is recovered the same
 * way, and the redelivery converges on the same event ID because the store reports
 * {@link AuditDeliveryOutcome#ALREADY_PRESENT}.
 *
 * <p>Any number of dispatchers may run this concurrently: claiming skips rows another
 * dispatcher holds, and settlement ignores a record whose claim this dispatcher no longer owns.
 */
@Service
public class AuditDispatchService {

    private final AuditOutboxClaimService claims;
    private final AuditPort auditPort;

    public AuditDispatchService(AuditOutboxClaimService claims, AuditPort auditPort) {
        this.claims = claims;
        this.auditPort = auditPort;
    }

    public AuditDispatchResult dispatchBatch() {
        List<UUID> failedEventIds = new ArrayList<>();

        Map<UUID, AuditSettlement> recovered = claims.recoverStaleClaims();
        recovered.forEach((eventId, settlement) -> {
            if (settlement == AuditSettlement.FAILED) {
                failedEventIds.add(eventId);
            }
        });

        // Fresh per batch, so a settlement can only ever match the claim this call made.
        String claimToken = UUID.randomUUID().toString();
        List<AuditOutbox> batch = claims.claimBatch(claimToken);

        Map<AuditSettlement, Integer> settlements = new EnumMap<>(AuditSettlement.class);
        for (AuditOutbox record : batch) {
            AuditSettlement settlement = deliverAndSettle(record, claimToken);
            settlements.merge(settlement, 1, Integer::sum);
            if (settlement == AuditSettlement.FAILED || settlement == AuditSettlement.CONFLICTED) {
                failedEventIds.add(record.eventId());
            }
        }
        return new AuditDispatchResult(recovered.size(), batch.size(), settlements, failedEventIds);
    }

    /**
     * Only the delivery is guarded. A settlement failure - the database going away - propagates
     * and aborts the batch, leaving the remaining records claimed for stale-claim recovery:
     * catching it here and settling "after error" would record a failure against an event the
     * store may already have accepted.
     */
    private AuditSettlement deliverAndSettle(AuditOutbox record, String claimToken) {
        AuditDeliveryOutcome outcome;
        try {
            outcome = auditPort.deliver(record.asEvent());
        } catch (RuntimeException deliveryError) {
            return claims.settleAfterError(record.eventId(), claimToken);
        }
        if (outcome == null) {
            return claims.settleAfterError(record.eventId(), claimToken);
        }
        return claims.settle(record.eventId(), claimToken, outcome);
    }
}
