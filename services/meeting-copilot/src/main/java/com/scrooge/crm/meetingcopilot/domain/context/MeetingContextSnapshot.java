package com.scrooge.crm.meetingcopilot.domain.context;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One meeting-specific context snapshot: the relevant, deduplicated,
 * budget-capped set of records selected for one generation run.
 *
 * <p>{@link #itemCount} and {@link #budgetUsed} are what
 * {@code ContextSelectionPolicy} (Phase 4) is measured against, kept here so
 * the size actually sent to the model is visible without re-summing items.
 */
@Entity
@Table(name = "meeting_context_snapshot")
public class MeetingContextSnapshot {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(name = "built_at", nullable = false)
    private Instant builtAt;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @Column(name = "budget_used", nullable = false)
    private int budgetUsed;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected MeetingContextSnapshot() {
    }

    private MeetingContextSnapshot(
            UUID id, UUID meetingId, Instant builtAt, int itemCount, int budgetUsed, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.builtAt = Objects.requireNonNull(builtAt, "builtAt");
        if (itemCount < 0) {
            throw new IllegalArgumentException("itemCount must not be negative");
        }
        if (budgetUsed < 0) {
            throw new IllegalArgumentException("budgetUsed must not be negative");
        }
        this.itemCount = itemCount;
        this.budgetUsed = budgetUsed;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Records a snapshot built from {@code itemCount} selected items totalling {@code budgetUsed}. */
    public static MeetingContextSnapshot build(
            UUID id, UUID meetingId, Instant builtAt, int itemCount, int budgetUsed, Instant now) {
        return new MeetingContextSnapshot(id, meetingId, builtAt, itemCount, budgetUsed, now);
    }

    /**
     * Updates the running totals after a tool call appends more items to this
     * meeting's one accumulating snapshot - the agentic redesign gathers on
     * demand, per question, rather than building the whole snapshot once.
     */
    public void recordAppend(Instant builtAt, int itemCount, int budgetUsed) {
        this.builtAt = Objects.requireNonNull(builtAt, "builtAt");
        if (itemCount < 0) {
            throw new IllegalArgumentException("itemCount must not be negative");
        }
        if (budgetUsed < 0) {
            throw new IllegalArgumentException("budgetUsed must not be negative");
        }
        this.itemCount = itemCount;
        this.budgetUsed = budgetUsed;
    }

    public UUID id() {
        return id;
    }

    public UUID meetingId() {
        return meetingId;
    }

    public Instant builtAt() {
        return builtAt;
    }

    public int itemCount() {
        return itemCount;
    }

    public int budgetUsed() {
        return budgetUsed;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
