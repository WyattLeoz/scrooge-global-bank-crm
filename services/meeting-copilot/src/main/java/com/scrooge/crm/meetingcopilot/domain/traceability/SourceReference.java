package com.scrooge.crm.meetingcopilot.domain.traceability;

import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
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
 * One record of provenance: a generated document, tied to one item that fed
 * it (invariant 3).
 *
 * <p>{@link #sourceKind}, {@link #sourceRef}, {@link #occurredAt},
 * {@link #title} and {@link #sourceUrl} are denormalized from the
 * originating {@code ContextItem} on purpose. A snapshot can be superseded
 * by a later regeneration, but a document's provenance must survive that -
 * traceability does not get to depend on the source row still being the
 * current one.
 */
@Entity
@Table(name = "source_reference")
public class SourceReference {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "context_item_id", nullable = false, updatable = false)
    private UUID contextItemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", nullable = false, length = 30, updatable = false)
    private SourceKind sourceKind;

    @Column(name = "source_ref", nullable = false, length = 255, updatable = false)
    private String sourceRef;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    // Nullable - see ContextItem's Javadoc; denormalized alongside sourceKind/sourceRef.
    @Column(name = "title", updatable = false)
    private String title;

    // Nullable - see ContextItem's Javadoc; denormalized alongside sourceKind/sourceRef.
    @Column(name = "source_url", updatable = false)
    private String sourceUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected SourceReference() {
    }

    private SourceReference(
            UUID id, UUID documentId, UUID contextItemId, SourceKind sourceKind,
            String sourceRef, Instant occurredAt, String title, String sourceUrl, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.documentId = Objects.requireNonNull(documentId, "documentId");
        this.contextItemId = Objects.requireNonNull(contextItemId, "contextItemId");
        this.sourceKind = Objects.requireNonNull(sourceKind, "sourceKind");
        this.sourceRef = Objects.requireNonNull(sourceRef, "sourceRef");
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
        this.title = title;
        this.sourceUrl = sourceUrl;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Records that {@code contextItemId} fed {@code documentId}, carrying its provenance forward. */
    public static SourceReference trace(
            UUID id, UUID documentId, UUID contextItemId, SourceKind sourceKind,
            String sourceRef, Instant occurredAt, String title, String sourceUrl, Instant now) {
        return new SourceReference(id, documentId, contextItemId, sourceKind, sourceRef, occurredAt, title, sourceUrl, now);
    }

    public UUID id() {
        return id;
    }

    public UUID documentId() {
        return documentId;
    }

    public UUID contextItemId() {
        return contextItemId;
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

    /** Null unless the originating context item had a genuine label. */
    public String title() {
        return title;
    }

    /** Null unless the originating context item had a genuine deep link. */
    public String sourceUrl() {
        return sourceUrl;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
