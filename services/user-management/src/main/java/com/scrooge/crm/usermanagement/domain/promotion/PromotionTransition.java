package com.scrooge.crm.usermanagement.domain.promotion;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "promotion_transition")
public class PromotionTransition {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "target_user_id", nullable = false, updatable = false)
    private UUID targetUserId;

    @Column(name = "initiated_by_user_id", nullable = false, updatable = false)
    private UUID initiatedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PromotionTransitionStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Null until the promotion completes. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** The only Client Service data retained by User Management. */
    @Column(name = "block_active", nullable = false)
    private boolean blockActive;

    /** Never a client list: only the count needed to decide whether promotion may complete. */
    @Column(name = "remaining_assignment_count", nullable = false)
    private int remainingAssignmentCount;

    @Column(name = "transfer_operation_id")
    private UUID transferOperationId;
    @Column(name = "transfer_target_agent_id")
    private UUID transferTargetAgentId;
    @Column(name = "transfer_actor_id")
    private UUID transferActorId;
    @Column(name = "transfer_correlation_id", length = 128)
    private String transferCorrelationId;
    @Column(name = "transferred_count")
    private Integer transferredCount;

    /** For JPA only. */
    protected PromotionTransition() {
    }

    private PromotionTransition(UUID id, String idempotencyKey, UUID targetUserId, UUID initiatedByUserId, Instant now) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        this.targetUserId = Objects.requireNonNull(targetUserId, "targetUserId must not be null");
        this.initiatedByUserId = Objects.requireNonNull(initiatedByUserId, "initiatedByUserId must not be null");
        this.status = PromotionTransitionStatus.PENDING;
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public static PromotionTransition start(UUID id, String idempotencyKey, UUID targetUserId, UUID initiatedByUserId,
            Instant now) {
        return new PromotionTransition(id, idempotencyKey, targetUserId, initiatedByUserId, now);
    }

    /** Records the minimal block response; only an active zero-count block is ready to promote. */
    public void recordBlock(boolean active, int remainingCount, Instant now) {
        if (remainingCount < 0) {
            throw new IllegalArgumentException("remainingAssignmentCount must not be negative");
        }
        requireMutable("record a Client Service block for");
        blockActive = active;
        remainingAssignmentCount = remainingCount;
        status = active && remainingCount == 0 ? PromotionTransitionStatus.READY : PromotionTransitionStatus.BLOCKED;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void beginTransfer(UUID target, UUID actor, String correlationId, Instant now) {
        if (transferTargetAgentId != null) {
            if (!transferTargetAgentId.equals(target)) throw new ProblemException(Problem.PROMOTION_CONFLICT);
            return;
        }
        if (status != PromotionTransitionStatus.PENDING && status != PromotionTransitionStatus.BLOCKED
                && status != PromotionTransitionStatus.READY) throw new ProblemException(Problem.PROMOTION_CONFLICT);
        transferOperationId = UUID.randomUUID();
        transferTargetAgentId = Objects.requireNonNull(target);
        transferActorId = Objects.requireNonNull(actor);
        transferCorrelationId = Objects.requireNonNull(correlationId);
        status = PromotionTransitionStatus.TRANSFERRING;
        updatedAt = now;
    }

    public void finishTransfer(int count, Instant now) {
        if (status != PromotionTransitionStatus.TRANSFERRING || count <= 0) throw new ProblemException(Problem.PROMOTION_CONFLICT);
        transferredCount = count;
        recordBlock(true, 0, now);
    }

    /** Only a definitive remote refusal can release an uncertain transfer reservation. */
    public void rejectTransfer(Instant now) {
        if (status != PromotionTransitionStatus.TRANSFERRING) throw new ProblemException(Problem.PROMOTION_CONFLICT);
        transferOperationId = null;
        transferTargetAgentId = null;
        transferActorId = null;
        transferCorrelationId = null;
        if (blockActive) recordBlock(true, remainingAssignmentCount, now);
        else {
            status = PromotionTransitionStatus.PENDING;
            updatedAt = now;
        }
    }

    public UUID transferOperationId() { return transferOperationId; }
    public UUID transferTargetAgentId() { return transferTargetAgentId; }
    public UUID transferActorId() { return transferActorId; }
    public String transferCorrelationId() { return transferCorrelationId; }
    public Integer transferredCount() { return transferredCount; }

    public void beginCompletion(Instant now) {
        if (status != PromotionTransitionStatus.READY && status != PromotionTransitionStatus.COMPLETING) {
            throw new ProblemException(Problem.PROMOTION_CONFLICT);
        }
        status = PromotionTransitionStatus.COMPLETING;
        updatedAt = now;
    }

    public void beginCancellation(Instant now) {
        if (status == PromotionTransitionStatus.COMPLETED || status == PromotionTransitionStatus.COMPLETING
                || status == PromotionTransitionStatus.TRANSFERRING) {
            throw new ProblemException(Problem.PROMOTION_CONFLICT);
        }
        if (status != PromotionTransitionStatus.CANCELLED) {
            status = PromotionTransitionStatus.CANCELLING;
            updatedAt = now;
        }
    }

    public void complete(Instant now) {
        if (status == PromotionTransitionStatus.COMPLETED) {
            return;
        }
        if ((status != PromotionTransitionStatus.READY && status != PromotionTransitionStatus.COMPLETING) || !blockActive || remainingAssignmentCount != 0) {
            throw new IllegalStateException("promotion requires an active Client Service block with zero assignments");
        }
        completedAt = Objects.requireNonNull(now, "now must not be null");
        updatedAt = completedAt;
        status = PromotionTransitionStatus.COMPLETED;
    }

    public void cancel(Instant now) {
        requireMutable("cancel");
        status = PromotionTransitionStatus.CANCELLED;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    private void requireMutable(String operation) {
        if (status == PromotionTransitionStatus.COMPLETED || status == PromotionTransitionStatus.CANCELLED) {
            throw new IllegalStateException("cannot " + operation + " a terminal promotion");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    public UUID id() { return id; }
    public String idempotencyKey() { return idempotencyKey; }
    public UUID targetUserId() { return targetUserId; }
    public UUID initiatedByUserId() { return initiatedByUserId; }
    public PromotionTransitionStatus status() { return status; }
    public boolean blockActive() { return blockActive; }
    public int remainingAssignmentCount() { return remainingAssignmentCount; }
    public Instant completedAt() { return completedAt; }
}
