package com.scrooge.crm.meetingcopilot.domain.context;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One record selected into a {@link MeetingContextSnapshot}.
 *
 * <p>{@link #contentHash} carries {@code ContextSelectionPolicy}'s (Phase 4)
 * duplicate-removal rule into the database:
 * {@code uq_context_item_snapshot_content_hash} rejects a second item with
 * the same hash in the same snapshot, so the dedupe invariant holds under
 * concurrency, not only in application code.
 */
@Entity
@Table(name = "context_item")
public class ContextItem {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "snapshot_id", nullable = false, updatable = false)
    private UUID snapshotId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", nullable = false, length = 30, updatable = false)
    private SourceKind sourceKind;

    @Column(name = "source_ref", nullable = false, length = 255, updatable = false)
    private String sourceRef;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "content", nullable = false, updatable = false)
    private String content;

    @Column(name = "content_hash", nullable = false, length = 64, updatable = false)
    private String contentHash;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    /** For JPA only. */
    protected ContextItem() {
    }

    private ContextItem(
            UUID id, UUID snapshotId, SourceKind sourceKind, String sourceRef,
            Instant occurredAt, String content, String contentHash, int ordinal) {
        this.id = Objects.requireNonNull(id, "id");
        this.snapshotId = Objects.requireNonNull(snapshotId, "snapshotId");
        this.sourceKind = Objects.requireNonNull(sourceKind, "sourceKind");
        this.sourceRef = Objects.requireNonNull(sourceRef, "sourceRef");
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
        this.content = Objects.requireNonNull(content, "content");
        this.contentHash = Objects.requireNonNull(contentHash, "contentHash");
        this.ordinal = ordinal;
    }

    /** Selects one record into a snapshot, at the given rank. */
    public static ContextItem select(
            UUID id, UUID snapshotId, SourceKind sourceKind, String sourceRef,
            Instant occurredAt, String content, String contentHash, int ordinal) {
        return new ContextItem(id, snapshotId, sourceKind, sourceRef, occurredAt, content, contentHash, ordinal);
    }

    public UUID id() {
        return id;
    }

    public UUID snapshotId() {
        return snapshotId;
    }

    public SourceKind sourceKind() {
        return sourceKind;
    }

    public String sourceRef() {
        return sourceRef;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String content() {
        return content;
    }

    public String contentHash() {
        return contentHash;
    }

    public int ordinal() {
        return ordinal;
    }
}
