package com.scrooge.crm.usermanagement.domain.promotion;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferResult;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferRejectedException;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException;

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

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Coordinates the durable, root-authorised Agent-to-Admin handover. */
@Service
public class PromotionService {
    private final MutationAuthorizationService authorization;
    private final PromotionTransitionRepository transitions;
    private final ClientTransitionPort clientTransitions;
    private final UserDirectoryService directory;
    private final AuditAppendService audit;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PromotionService(MutationAuthorizationService authorization, PromotionTransitionRepository transitions,
            ClientTransitionPort clientTransitions, UserDirectoryService directory, AuditAppendService audit,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.authorization = authorization;
        this.transitions = transitions;
        this.clientTransitions = clientTransitions;
        this.directory = directory;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public Optional<PromotionTransition> current(Actor actor, UUID targetUserId) {
        if (actor.role() != Role.ROOT_ADMIN) throw new OperationNotPermittedException(UserOperation.START_PROMOTION);
        return transitions.findFirstByTargetUserIdOrderByCreatedAtDesc(targetUserId);
    }

    public PromotionTransition start(Actor actor, UUID targetUserId, String idempotencyKey, CorrelationId correlationId) {
        PromotionTransition transition = transactions.execute(status -> {
            AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.START_PROMOTION, targetUserId);
            if (authorized.target().status() != AccountStatus.ACTIVE) throw new UserStatusConflictException(targetUserId);
            var replay = transitions.findByIdempotencyKey(idempotencyKey);
            if (replay.isPresent()) {
                if (!replay.get().targetUserId().equals(targetUserId)) throw new PromotionConflictException();
                return replay.get();
            }
            var latest = transitions.findFirstByTargetUserIdOrderByCreatedAtDesc(targetUserId);
            if (latest.isPresent() && !terminal(latest.get())) return latest.get();
            PromotionTransition created = PromotionTransition.start(UUID.randomUUID(), idempotencyKey, targetUserId,
                    authorized.actor().id(), now());
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_STARTED, idempotencyKey),
                    AuditAction.USER_PROMOTION_STARTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), targetUserId,
                    correlationId, AuditPayload.empty());
            return transitions.save(created);
        });
        if (terminal(transition) || inProgress(transition)) return transition;
        return refresh(actor, targetUserId, transition.id());
    }

    public PromotionTransition refresh(Actor actor, UUID targetUserId, UUID transitionId) {
        requireRoot(actor, UserOperation.START_PROMOTION);
        PromotionTransition transition = transactions.execute(status -> {
            authorization.authorize(actor, UserOperation.START_PROMOTION, targetUserId);
            return bound(transitionId, targetUserId);
        });
        if (transition.status() == PromotionTransitionStatus.TRANSFERRING) {
            return transferClients(actor, targetUserId, transitionId, transition.transferTargetAgentId(),
                    new CorrelationId(transition.transferCorrelationId())).transition();
        }
        if (terminal(transition) || inProgress(transition)) return transition;
        ClientTransitionState state = clientTransitions.blockAssignments(transitionId, targetUserId);
        return transactions.execute(status -> {
            PromotionTransition found = bound(transitionId, targetUserId);
            if (!terminal(found) && !inProgress(found) && found.transferredCount() == null) found.recordBlock(state.blockActive(), state.remainingAssignmentCount(), now());
            return found;
        });
    }

    /** Moves the target's remaining clients to a receiving Agent while the handover is still open. */
    public ClientTransferOutcome transferClients(Actor actor, UUID targetUserId, UUID transitionId, UUID targetAgentId,
            CorrelationId correlationId) {
        requireRoot(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS);
        PromotionTransition reserved = transactions.execute(status -> {
            authorization.authorize(actor, UserOperation.TRANSFER_PROMOTION_CLIENTS, targetUserId);
            PromotionTransition transition = bound(transitionId, targetUserId);
            if (!transferable(transition) && transition.status() != PromotionTransitionStatus.TRANSFERRING) {
                throw new PromotionConflictException();
            }
            if (transition.transferTargetAgentId() == null) {
                if (!transition.blockActive()) throw new PromotionConflictException();
                requireEligibleReceiver(actor, targetUserId, targetAgentId);
            }
            transition.beginTransfer(targetAgentId, actor.userId(), correlationId.value(), now());
            return transition;
        });
        if (reserved.transferredCount() != null) return new ClientTransferOutcome(reserved, reserved.transferredCount());
        UUID operationId = reserved.transferOperationId();
        ClientTransferResult result;
        try {
            result = clientTransitions.transferAssignments(transitionId, targetUserId, targetAgentId, operationId,
                    new CorrelationId(reserved.transferCorrelationId()));
        } catch (ClientTransferRejectedException refused) {
            // CM has durably refused this operation ID. Delayed calls cannot later commit it.
            transactions.executeWithoutResult(status -> {
                PromotionTransition found = bound(transitionId, targetUserId);
                if (operationId.equals(found.transferOperationId()) && found.status() == PromotionTransitionStatus.TRANSFERRING) {
                    found.rejectTransfer(now());
                }
            });
            throw refused;
        }
        if (!result.state().readyForPromotion() || result.transferredCount() <= 0) {
            throw new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE");
        }
        return transactions.execute(status -> {
            PromotionTransition found = bound(transitionId, targetUserId);
            if (!operationId.equals(found.transferOperationId())) throw new PromotionConflictException();
            if (found.transferredCount() != null) return new ClientTransferOutcome(found, found.transferredCount());
            found.finishTransfer(result.transferredCount(), now());
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED, transitionId.toString()),
                    AuditAction.USER_PROMOTION_CLIENTS_TRANSFERRED, AuditOutcome.SUCCEEDED, found.transferActorId(), targetUserId,
                    new CorrelationId(found.transferCorrelationId()), AuditPayload.empty());
            return new ClientTransferOutcome(found, result.transferredCount());
        });
    }

    public PromotionTransition complete(Actor actor, UUID targetUserId, UUID transitionId, CorrelationId correlationId) {
        PromotionTransition observed = transitions.findById(transitionId).orElseThrow(PromotionConflictException::new);
        if (!observed.targetUserId().equals(targetUserId)) throw new PromotionConflictException();
        if (observed.status() == PromotionTransitionStatus.COMPLETED) {
            return transactions.execute(status -> {
                authorization.authorize(actor, UserOperation.COMPLETE_PROMOTION_REPLAY, targetUserId);
                return bound(transitionId, targetUserId);
            });
        }
        transactions.executeWithoutResult(status -> {
            authorization.authorize(actor, UserOperation.COMPLETE_PROMOTION, targetUserId);
            bound(transitionId, targetUserId).beginCompletion(now());
        });
        ClientTransitionState state = clientTransitions.findTransition(transitionId, targetUserId);
        if (!state.readyForPromotion()) {
            transactions.executeWithoutResult(status -> bound(transitionId, targetUserId)
                    .recordBlock(state.blockActive(), state.remainingAssignmentCount(), now()));
            throw new PromotionConflictException();
        }
        return transactions.execute(status -> {
            AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.COMPLETE_PROMOTION, targetUserId);
            PromotionTransition transition = bound(transitionId, targetUserId);
            if (transition.status() != PromotionTransitionStatus.COMPLETING) throw new PromotionConflictException();
            transition.complete(now());
            authorized.target().promoteToAdmin(now());
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_ROLE_CHANGED, transition.id().toString()),
                    AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, authorized.actor().id(), targetUserId,
                    correlationId, AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.ROLE, Role.AGENT.name(), Role.ADMIN.name()))));
            return transition;
        });
    }

    public PromotionTransition cancel(Actor actor, UUID targetUserId, UUID transitionId, CorrelationId correlationId) {
        requireRoot(actor, UserOperation.CANCEL_PROMOTION);
        PromotionTransition transition = transactions.execute(status -> {
            authorization.authorize(actor, UserOperation.CANCEL_PROMOTION, targetUserId);
            PromotionTransition found = bound(transitionId, targetUserId);
            found.beginCancellation(now());
            return found;
        });
        if (transition.status() == PromotionTransitionStatus.CANCELLED) return transition;
        clientTransitions.cancelTransition(transitionId, targetUserId);
        return transactions.execute(status -> {
            PromotionTransition found = bound(transitionId, targetUserId);
            if (found.status() != PromotionTransitionStatus.CANCELLING) throw new PromotionConflictException();
            found.cancel(now());
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_PROMOTION_CANCELLED, found.id().toString()),
                    AuditAction.USER_PROMOTION_CANCELLED, AuditOutcome.SUCCEEDED, actor.userId(), targetUserId,
                    correlationId, AuditPayload.empty());
            return found;
        });
    }

    private static void requireRoot(Actor actor, UserOperation operation) {
        if (actor.role() != Role.ROOT_ADMIN) throw new OperationNotPermittedException(operation);
    }

    private PromotionTransition bound(UUID id, UUID target) {
        PromotionTransition found = transitions.findByIdForUpdate(id).orElseThrow(PromotionConflictException::new);
        if (!found.targetUserId().equals(target)) throw new PromotionConflictException();
        return found;
    }

    private static boolean terminal(PromotionTransition transition) {
        return transition.status() == PromotionTransitionStatus.COMPLETED || transition.status() == PromotionTransitionStatus.CANCELLED;
    }

    private static boolean inProgress(PromotionTransition transition) {
        return transition.status() == PromotionTransitionStatus.TRANSFERRING
                || transition.status() == PromotionTransitionStatus.COMPLETING || transition.status() == PromotionTransitionStatus.CANCELLING;
    }

    /** Ownership may be resolved only while the handover can still change. */
    private static boolean transferable(PromotionTransition transition) {
        return transition.status() == PromotionTransitionStatus.PENDING
                || transition.status() == PromotionTransitionStatus.BLOCKED
                || transition.status() == PromotionTransitionStatus.READY;
    }

    /** A receiving Agent must be a different, existing, active Agent in this directory. */
    private void requireEligibleReceiver(Actor actor, UUID targetUserId, UUID targetAgentId) {
        if (targetAgentId.equals(targetUserId)) throw new IneligibleTransferTargetException();
        CrmUser receiver;
        try {
            receiver = directory.view(actor, targetAgentId);
        } catch (UserNotFoundException notFound) {
            throw new IneligibleTransferTargetException();
        }
        if (receiver.role() != Role.AGENT || receiver.status() != AccountStatus.ACTIVE) {
            throw new IneligibleTransferTargetException();
        }
    }

    /** The refreshed transition plus how many clients moved, for the API response. */
    public record ClientTransferOutcome(PromotionTransition transition, int transferredCount) {}

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
}
