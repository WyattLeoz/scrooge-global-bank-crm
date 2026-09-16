package com.scrooge.crm.usermanagement.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Coordinates the durable, root-authorised Agent-to-Admin handover. */
@Service
public class PromotionService {
    private final MutationAuthorizationService authorization;
    private final PromotionTransitionRepository transitions;
    private final ClientTransitionPort clientTransitions;
    private final AuditAppendService audit;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PromotionService(MutationAuthorizationService authorization, PromotionTransitionRepository transitions,
            ClientTransitionPort clientTransitions, AuditAppendService audit, PlatformTransactionManager transactionManager,
            Clock clock) {
        this.authorization = authorization;
        this.transitions = transitions;
        this.clientTransitions = clientTransitions;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Persists the local intent before the remote block call, allowing safe same-ID replay after outages. */
    public PromotionTransition start(Actor actor, UUID targetUserId, String idempotencyKey, CorrelationId correlationId) {
        PromotionTransition transition = transactions.execute(status -> {
            AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.START_PROMOTION, targetUserId);
            return transitions.findByIdempotencyKey(idempotencyKey).orElseGet(() -> {
                PromotionTransition created = PromotionTransition.start(UUID.randomUUID(), idempotencyKey, targetUserId,
                        authorized.actor().id(), now());
                audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_STARTED, idempotencyKey),
                        AuditAction.USER_PROMOTION_STARTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), targetUserId,
                        correlationId, AuditPayload.empty());
                return transitions.save(created);
            });
        });
        ClientTransitionState state = clientTransitions.blockAssignments(transition.id(), transition.targetUserId());
        return transactions.execute(status -> recordBlock(transition.id(), state));
    }

    /** Completes only when Client Service still reports an active block with zero assignments. */
    public PromotionTransition complete(Actor actor, UUID targetUserId, UUID transitionId, CorrelationId correlationId) {
        ClientTransitionState state = clientTransitions.findTransition(transitionId);
        if (!state.readyForPromotion()) {
            throw new IllegalStateException("promotion transition is not ready");
        }
        return transactions.execute(status -> {
            AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.COMPLETE_PROMOTION, targetUserId);
            PromotionTransition transition = transitions.findByIdForUpdate(transitionId)
                    .orElseThrow(() -> new IllegalStateException("promotion transition not found"));
            if (!transition.targetUserId().equals(targetUserId)) {
                throw new IllegalStateException("promotion transition target does not match");
            }
            transition.recordBlock(state.blockActive(), state.remainingAssignmentCount(), now());
            if (transition.status() != PromotionTransitionStatus.COMPLETED) {
                authorized.target().promoteToAdmin(now());
                transition.complete(now());
                audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_ROLE_CHANGED, transition.id().toString()),
                        AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, authorized.actor().id(), targetUserId,
                        correlationId, AuditPayload.of(AuditChangeSet.of(
                                new AuditChange(AuditField.ROLE, Role.AGENT.name(), Role.ADMIN.name()))));
            }
            return transition;
        });
    }

    private PromotionTransition recordBlock(UUID transitionId, ClientTransitionState state) {
        PromotionTransition transition = transitions.findByIdForUpdate(transitionId)
                .orElseThrow(() -> new IllegalStateException("promotion transition not found"));
        transition.recordBlock(state.blockActive(), state.remainingAssignmentCount(), now());
        return transition;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
