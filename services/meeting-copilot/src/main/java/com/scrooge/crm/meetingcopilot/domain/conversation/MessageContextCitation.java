package com.scrooge.crm.meetingcopilot.domain.conversation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Records that one {@code ContextItem} was actually surfaced to the model
 * while answering a specific {@link ConversationMessage} - so sources render
 * under the reply that used them, not as a permanent all-sources dump. The
 * agentic-retrieval counterpart to {@code SourceReference} (which traces a
 * *document*, not a chat turn, back to its sources).
 */
@Entity
@Table(name = "message_context_citation")
public class MessageContextCitation {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(name = "context_item_id", nullable = false, updatable = false)
    private UUID contextItemId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected MessageContextCitation() {
    }

    private MessageContextCitation(UUID id, UUID messageId, UUID contextItemId, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.messageId = Objects.requireNonNull(messageId, "messageId");
        this.contextItemId = Objects.requireNonNull(contextItemId, "contextItemId");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Records that {@code contextItemId} was cited while producing {@code messageId}. */
    public static MessageContextCitation cite(UUID id, UUID messageId, UUID contextItemId, Instant now) {
        return new MessageContextCitation(id, messageId, contextItemId, now);
    }

    public UUID id() {
        return id;
    }

    public UUID messageId() {
        return messageId;
    }

    public UUID contextItemId() {
        return contextItemId;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
