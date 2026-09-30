package com.scrooge.crm.meetingcopilot.domain.conversation;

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
 * One turn in a {@link MeetingConversation} - either the Agent's own message
 * or the assistant's reply. {@link #ordinal} fixes display and history order
 * within one conversation, the same role {@code ContextItem.ordinal} plays
 * within a snapshot.
 */
@Entity
@Table(name = "conversation_message")
public class ConversationMessage {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20, updatable = false)
    private MessageRole role;

    @Column(name = "content", nullable = false, updatable = false)
    private String content;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected ConversationMessage() {
    }

    private ConversationMessage(UUID id, UUID conversationId, MessageRole role, String content, int ordinal, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.conversationId = Objects.requireNonNull(conversationId, "conversationId");
        this.role = Objects.requireNonNull(role, "role");
        this.content = Objects.requireNonNull(content, "content");
        this.ordinal = ordinal;
        this.createdAt = Objects.requireNonNull(now, "now");
    }

    /** Writes one turn of a conversation. */
    public static ConversationMessage write(UUID id, UUID conversationId, MessageRole role, String content, int ordinal, Instant now) {
        return new ConversationMessage(id, conversationId, role, content, ordinal, now);
    }

    public UUID id() {
        return id;
    }

    public UUID conversationId() {
        return conversationId;
    }

    public MessageRole role() {
        return role;
    }

    public String content() {
        return content;
    }

    public int ordinal() {
        return ordinal;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
