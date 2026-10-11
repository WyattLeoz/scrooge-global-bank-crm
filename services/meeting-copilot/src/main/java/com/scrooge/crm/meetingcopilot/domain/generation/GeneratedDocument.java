package com.scrooge.crm.meetingcopilot.domain.generation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One AI-generated draft belonging to a meeting pack.
 *
 * <p>Always a draft (invariant 2): {@link #status} only ever reaches
 * {@link DocumentStatus#APPROVED} through an explicit Agent action via
 * {@code DocumentReviewService}, which consults {@code DocumentReviewPolicy}
 * for every transition before calling {@link #applyEdit} or {@link #approve}
 * here - this entity does not decide legality itself, only applies an
 * already-decided status.
 *
 * <p>{@link #editedAt} is null until the first {@link #applyEdit}, and is
 * what {@code DocumentReviewPolicy} reads to decide whether a regeneration
 * may quietly replace the current version (never edited) or must land as
 * {@link DocumentStatus#NEEDS_REVIEW} instead (an edit already happened, and
 * regeneration must never silently overwrite it).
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

    @Column(name = "version", nullable = false, updatable = false)
    private int version;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Nullable: null until the first agent edit - see the class Javadoc for why
    // DocumentReviewPolicy reads this to decide a regeneration's resulting status.
    @Column(name = "edited_at")
    private Instant editedAt;

    // Nullable: documents saved before multi-chat recorded no source chat and nothing can reconstruct it. The chat
    // may since have been deleted - deletion is soft, so this still names a row.
    @Column(name = "source_chat_id", updatable = false)
    private UUID sourceChatId;

    /** For JPA only. */
    protected GeneratedDocument() {
    }

    private GeneratedDocument(
            UUID id, UUID meetingId, UUID packId, DocumentKind kind,
            DocumentStatus status, String body, int version, Instant editedAt, UUID sourceChatId, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.packId = Objects.requireNonNull(packId, "packId");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.status = Objects.requireNonNull(status, "status");
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1");
        }
        this.version = version;
        this.body = Objects.requireNonNull(body, "body");
        this.editedAt = editedAt;
        this.sourceChatId = sourceChatId;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    /** Writes the first version of one generated draft that is not tied to a chat. */
    public static GeneratedDocument generate(
            UUID id, UUID meetingId, UUID packId, DocumentKind kind,
            DocumentStatus status, String body, Instant now) {
        return new GeneratedDocument(id, meetingId, packId, kind, status, body, 1, null, null, now);
    }

    /** Writes the first version of a draft promoted from a reply in {@code sourceChatId}. */
    public static GeneratedDocument generate(
            UUID id, UUID meetingId, UUID packId, DocumentKind kind,
            DocumentStatus status, String body, UUID sourceChatId, Instant now) {
        return new GeneratedDocument(id, meetingId, packId, kind, status, body, 1, null,
                Objects.requireNonNull(sourceChatId, "sourceChatId"), now);
    }

    /**
     * Writes a new version superseding {@code previous} - a new row, never a
     * mutation of the old one, so an agent's review of the previous version
     * is never silently overwritten.
     *
     * @param newStatus the status {@code DocumentReviewPolicy} decided for this new version
     */
    public static GeneratedDocument regenerate(UUID id, GeneratedDocument previous, DocumentStatus newStatus, String body, Instant now) {
        Objects.requireNonNull(previous, "previous");
        // A new version of a document still came from the chat the first version did.
        return new GeneratedDocument(
                id, previous.meetingId, previous.packId, previous.kind, newStatus, body, previous.version + 1, null,
                previous.sourceChatId, now);
    }

    /**
     * Applies an agent's edit. {@code newStatus} is decided by
     * {@code DocumentReviewPolicy}, not by this method.
     */
    public void applyEdit(String newBody, DocumentStatus newStatus, Instant now) {
        this.body = Objects.requireNonNull(newBody, "newBody");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
        this.editedAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    /** Applies an agent's approval. Legality is {@code DocumentReviewPolicy}'s to decide, not this method's. */
    public void approve(Instant now) {
        this.status = DocumentStatus.APPROVED;
        this.updatedAt = Objects.requireNonNull(now, "now");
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

    /** Null until the first {@link #applyEdit}. */
    public Instant editedAt() {
        return editedAt;
    }

    public boolean wasEdited() {
        return editedAt != null;
    }

    /** The chat this document was promoted from; empty for documents saved before chats were recorded. */
    public Optional<UUID> sourceChatId() {
        return Optional.ofNullable(sourceChatId);
    }
}
