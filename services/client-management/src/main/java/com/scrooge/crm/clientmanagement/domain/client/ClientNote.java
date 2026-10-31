package com.scrooge.crm.clientmanagement.domain.client;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An Agent's note about a client. A pinned note is a short fact kept in view whenever the Agent
 * opens the client. Notes belong to the client, so they follow it to a new owning Agent.
 */
@Entity
@Table(name = "client_note")
public class ClientNote {

    public static final int MAX_BODY_LENGTH = 2000;
    public static final int MAX_PINNED_LENGTH = 160;

    @Id
    @Column(name = "note_id", nullable = false, updatable = false)
    private UUID noteId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "author_id", nullable = false, updatable = false, length = 100)
    private String authorId;

    @Column(name = "body", nullable = false, length = MAX_BODY_LENGTH)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 16)
    private ClientNoteKind kind;

    @Column(name = "pinned", nullable = false)
    private boolean pinned;

    @Column(name = "remind_on")
    private LocalDate remindOn;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(name = "record_version", nullable = false)
    private long recordVersion;

    protected ClientNote() {
    }

    private ClientNote(String legalEntityId, UUID clientId, String authorId, String body, ClientNoteKind kind,
                       boolean pinned, LocalDate remindOn, Instant now) {
        this.noteId = UUID.randomUUID();
        this.legalEntityId = legalEntityId;
        this.clientId = clientId;
        this.authorId = authorId;
        this.body = body;
        this.kind = kind;
        this.pinned = pinned;
        this.remindOn = remindOn;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static ClientNote write(String legalEntityId, UUID clientId, String authorId, String body,
                                   ClientNoteKind kind, boolean pinned, LocalDate remindOn, Instant now) {
        String text = validBody(body, pinned);
        return new ClientNote(legalEntityId, clientId, authorId, text, kind, pinned, remindOn, now);
    }

    /**
     * Applies the given changes; a {@code null} argument leaves that part alone. Kind can only be
     * replaced; the reminder date is replaced by {@code newRemindOn} or removed with {@code clearRemindOn}.
     */
    void revise(String newBody, ClientNoteKind newKind, Boolean newPinned, LocalDate newRemindOn, boolean clearRemindOn,
                Instant now) {
        boolean nextPinned = newPinned == null ? pinned : newPinned;
        this.body = validBody(newBody == null ? body : newBody, nextPinned);
        if (newKind != null) {
            this.kind = newKind;
        }
        this.pinned = nextPinned;
        if (clearRemindOn) {
            this.remindOn = null;
        } else if (newRemindOn != null) {
            this.remindOn = newRemindOn;
        }
        this.updatedAt = now;
    }

    void delete(Instant now) {
        this.deletedAt = now;
        this.updatedAt = now;
    }

    /** Trims the text and checks its length: at most 2000 characters, or 160 for a pinned fact. */
    static String validBody(String body, boolean pinned) {
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw new ClientValidationException("body", "Write something before saving");
        }
        if (text.length() > MAX_BODY_LENGTH) {
            throw new ClientValidationException("body", "A note can be at most " + MAX_BODY_LENGTH + " characters");
        }
        if (pinned && text.length() > MAX_PINNED_LENGTH) {
            throw new ClientValidationException("body", "A pinned fact can be at most " + MAX_PINNED_LENGTH + " characters");
        }
        return text;
    }

    public UUID noteId() {
        return noteId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String authorId() {
        return authorId;
    }

    public String body() {
        return body;
    }

    public ClientNoteKind kind() {
        return kind;
    }

    public boolean pinned() {
        return pinned;
    }

    /** The day the Agent asked to be reminded about this note, if any. */
    public LocalDate remindOn() {
        return remindOn;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public long recordVersion() {
        return recordVersion;
    }
}
