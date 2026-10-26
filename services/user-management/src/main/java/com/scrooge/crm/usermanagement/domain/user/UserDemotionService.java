package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.clienttransition.CompletedPromotionReleasePort;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransitionRepository;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransitionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Releases remote guards outside local locks, then commits role, session revocation and audit together. */
@Service
public class UserDemotionService {
    private final MutationAuthorizationService authorization;
    private final PromotionTransitionRepository promotions;
    private final CompletedPromotionReleasePort clients;
    private final SessionLifecycleService sessions;
    private final AuditAppendService audit;
    private final AuditOutboxRepository receipts;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public UserDemotionService(MutationAuthorizationService authorization, PromotionTransitionRepository promotions,
            CompletedPromotionReleasePort clients, SessionLifecycleService sessions, AuditAppendService audit,
            AuditOutboxRepository receipts, PlatformTransactionManager manager, Clock clock) {
        this.authorization = authorization;
        this.promotions = promotions;
        this.clients = clients;
        this.sessions = sessions;
        this.audit = audit;
        this.receipts = receipts;
        this.transactions = new TransactionTemplate(manager);
        this.clock = clock;
    }

    public void demote(Actor actor, UUID userId, String requestKey, CorrelationId correlationId) {
        var key = AuditIdempotencyKey.forRequest(AuditAction.USER_ROLE_CHANGED, "demotion:" + requestKey);
        boolean replay = transactions.execute(status -> {
            var target = authorization.authorize(actor, UserOperation.DEMOTE_USER, userId).target();
            if (replayed(key, actor, userId)) return true;
            requireDemotable(target);
            return false;
        });
        if (replay) return;
        promotions.findFirstByTargetUserIdOrderByCreatedAtDesc(userId).ifPresent(transition -> {
            if (transition.status() != PromotionTransitionStatus.COMPLETED) throw new ProblemException(Problem.PROMOTION_CONFLICT);
            clients.releaseCompletedTransition(transition.id(), userId);
        });
        transactions.executeWithoutResult(status -> {
            var authorized = authorization.authorize(actor, UserOperation.DEMOTE_USER, userId);
            if (replayed(key, actor, userId)) return;
            requireDemotable(authorized.target());
            authorized.target().demoteToAgent(clock.instant());
            sessions.terminateAllForUser(authorized.target(), SessionTerminationReason.ADMINISTRATIVE);
            audit.append(key, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, authorized.actor().id(), userId,
                    correlationId, AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.ROLE, "ADMIN", "AGENT"))));
        });
    }

    private boolean replayed(AuditIdempotencyKey key, Actor actor, UUID userId) {
        var saved = receipts.findByIdempotencyKey(key.value());
        if (saved.isEmpty()) return false;
        if (!actor.userId().equals(saved.get().actorUserId()) || !userId.equals(saved.get().targetUserId())) {
            throw new ProblemException(Problem.PROMOTION_CONFLICT);
        }
        return true;
    }

    private void requireDemotable(CrmUser user) {
        if (user.role() != Role.ADMIN || user.status() != AccountStatus.ACTIVE || user.credentialTransitionId() != null) {
            throw new ProblemException(Problem.USER_STATUS_CONFLICT, user.id());
        }
    }
}
