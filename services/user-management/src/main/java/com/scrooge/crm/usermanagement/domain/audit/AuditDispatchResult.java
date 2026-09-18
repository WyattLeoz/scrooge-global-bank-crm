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

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * What one dispatch batch did.
 *
 * <p>Returned rather than logged by the domain so the infrastructure scheduler can decide
 * whether to keep draining, turn the counts into metrics and raise the operational alert,
 * without the domain importing a logging or metrics library.
 *
 * @param recoveredClaims stale claims returned to PENDING or FAILED before claiming
 * @param claimed records this batch took ownership of
 * @param settlements how each claimed record was settled; absent keys mean zero
 * @param failedEventIds events that reached FAILED during this batch - an exhausted attempt
 *        budget, a conflicting final record, or an expired claim on the last attempt. Each one
 *        now waits for redrive and must be alerted on.
 */
public record AuditDispatchResult(
        int recoveredClaims,
        int claimed,
        Map<AuditSettlement, Integer> settlements,
        List<UUID> failedEventIds) {

    public AuditDispatchResult {
        if (recoveredClaims < 0) {
            throw new IllegalArgumentException("recoveredClaims must not be negative");
        }
        if (claimed < 0) {
            throw new IllegalArgumentException("claimed must not be negative");
        }
        settlements = Map.copyOf(Objects.requireNonNull(settlements, "settlements must not be null"));
        failedEventIds = List.copyOf(Objects.requireNonNull(failedEventIds, "failedEventIds must not be null"));
    }

    public int settled(AuditSettlement settlement) {
        return settlements.getOrDefault(settlement, 0);
    }

    /**
     * Whether the batch came back full, which means more records may be waiting. A short batch
     * means the dispatchable backlog is drained for now.
     */
    public boolean claimedFullBatch(int batchSize) {
        return claimed >= batchSize;
    }
}
