package com.scrooge.crm.meetingcopilot.domain.conversation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One meeting's chat thread with the copilot - one per meeting, created
 * lazily on the first message. Replaces the fixed two-document "Smart
 * Meeting Pack" generation run with an ongoing conversation the Agent can
 * draw draft documents from.
 */
@Entity
@Table(name = "meeting_conversation")
public class MeetingConversation {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    /** For JPA only. */
    protected MeetingConversation() {
    }

    private MeetingConversation(UUID id, UUID meetingId, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.createdAt = Objects.requireNonNull(now, "now");
        this.lastMessageAt = now;
    }

    /** Starts a meeting's conversation on its first message. */
    public static MeetingConversation start(UUID id, UUID meetingId, Instant now) {
        return new MeetingConversation(id, meetingId, now);
    }

    /** Bumps the activity timestamp after a new message is written. */
    public void recordActivity(Instant now) {
        this.lastMessageAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() {
        return id;
    }

    public UUID meetingId() {
        return meetingId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant lastMessageAt() {
        return lastMessageAt;
    }
}
