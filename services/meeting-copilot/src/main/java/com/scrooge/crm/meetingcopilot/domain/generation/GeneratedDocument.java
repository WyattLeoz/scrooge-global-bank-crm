package com.scrooge.crm.meetingcopilot.domain.generation;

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
 * One AI-generated draft belonging to a meeting pack.
 *
 * <p>Always a draft (invariant 2): {@link #status} only ever reaches
 * {@link DocumentStatus#APPROVED} through an explicit Agent action, and
 * nothing in this service sends a document anywhere on its own. Mutators for
 * that review workflow - approve, edit, regenerate - are added in Phase 6's
 * {@code DocumentReviewService}, alongside the {@code DocumentReviewPolicy}
 * that owns the legal transitions between statuses.
 */
@Entity
@Table(name = "generated_document")
public class GeneratedDocument {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(name = "pack_id", nullable = false, updatable = false)
    private UUID packId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 30, updatable = false)
    private DocumentKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private DocumentStatus status;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected GeneratedDocument() {
    }

    private GeneratedDocument(
            UUID id, UUID meetingId, UUID packId, DocumentKind kind,
            DocumentStatus status, String body, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.packId = Objects.requireNonNull(packId, "packId");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.status = Objects.requireNonNull(status, "status");
        this.version = 1;
        this.body = Objects.requireNonNull(body, "body");
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    /** Writes the first version of one generated draft. */
    public static GeneratedDocument generate(
            UUID id, UUID meetingId, UUID packId, DocumentKind kind,
            DocumentStatus status, String body, Instant now) {
        return new GeneratedDocument(id, meetingId, packId, kind, status, body, now);
    }

    public UUID id() {
        return id;
    }

    public UUID meetingId() {
        return meetingId;
    }

    public UUID packId() {
        return packId;
    }

    public DocumentKind kind() {
        return kind;
    }

    public DocumentStatus status() {
        return status;
    }

    public int version() {
        return version;
    }

    public String body() {
        return body;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
