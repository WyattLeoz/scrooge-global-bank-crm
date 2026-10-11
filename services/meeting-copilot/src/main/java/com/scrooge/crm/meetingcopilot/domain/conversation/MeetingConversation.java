package com.scrooge.crm.meetingcopilot.domain.conversation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One chat thread with the copilot. A meeting can have many; each keeps its own history, while the meeting's
 * context snapshot (what the copilot has looked up) stays shared across all of them. The table keeps the name it
 * had when a meeting had exactly one conversation, so every old message still points at the row it always did.
 *
 * <p>Every meeting has at most one <em>default</em> chat. It is the one the legacy
 * {@code /conversation/messages} endpoints read and write, and the one the pre-multi-chat messages were migrated
 * into.
 *
 * <p>Deleting is soft: the row and its messages stay (documents saved from the chat keep naming it), but the chat
 * is hidden from the Agent and can no longer be written to or read.
 */
@Entity
@Table(name = "meeting_conversation")
public class MeetingConversation {

    /** What the column holds, and the cap a rename enforces. */
    public static final int MAX_TITLE_LENGTH = 80;

    /** The title of a meeting's default chat, including the one every pre-multi-chat conversation became. */
    public static final String DEFAULT_TITLE = "Conversation";

    /** The title of a chat that has no message yet; the first message replaces it. */
    public static final String NEW_CHAT_TITLE = "New chat";

    private static final int AUTO_TITLE_LENGTH = 40;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    @Column(name = "title", nullable = false, length = MAX_TITLE_LENGTH)
    private String title;

    @Column(name = "is_default", nullable = false, updatable = false)
    private boolean defaultChat;

    /** Null means not deleted; otherwise the moment the chat was hidden from the Agent. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** For JPA only. */
    protected MeetingConversation() {
    }

    private MeetingConversation(UUID id, UUID meetingId, String title, boolean defaultChat, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.title = Objects.requireNonNull(title, "title");
        this.defaultChat = defaultChat;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.lastMessageAt = now;
    }

    /** Starts a meeting's default chat - what the legacy single-conversation endpoints write to. */
    public static MeetingConversation start(UUID id, UUID meetingId, Instant now) {
        return new MeetingConversation(id, meetingId, DEFAULT_TITLE, true, now);
    }

    /** Starts an additional, empty chat the Agent opened with "New chat". */
    public static MeetingConversation create(UUID id, UUID meetingId, Instant now) {
        return new MeetingConversation(id, meetingId, NEW_CHAT_TITLE, false, now);
    }

    /**
     * The title a chat gets from its first message: whitespace collapsed, at most {@value #AUTO_TITLE_LENGTH}
     * characters, cut at a word boundary and marked with an ellipsis when it was shortened.
     */
    static String titleFrom(String firstMessage) {
        String collapsed = firstMessage.strip().replaceAll("\\s+", " ");
        if (collapsed.length() <= AUTO_TITLE_LENGTH) {
            return collapsed;
        }
        int cut = collapsed.lastIndexOf(' ', AUTO_TITLE_LENGTH);
        if (cut <= 0) {
            cut = AUTO_TITLE_LENGTH;
            if (Character.isHighSurrogate(collapsed.charAt(cut - 1))) {
                cut--; // never leave half an emoji at the end of a title
            }
        }
        return collapsed.substring(0, cut) + "…";
    }

    /**
     * Names the chat after its first message. Only a chat still called "New chat" is renamed, so a title the Agent
     * chose is never overwritten and the default chat keeps "Conversation".
     */
    public void titleFromFirstMessage(String firstMessage) {
        if (NEW_CHAT_TITLE.equals(title) && !firstMessage.isBlank()) {
            this.title = titleFrom(firstMessage);
        }
    }

    /**
     * The Agent's own title for the chat.
     *
     * @throws IllegalArgumentException if the title is blank or longer than {@value #MAX_TITLE_LENGTH} characters
     *                                  once trimmed
     */
    public void rename(String newTitle) {
        String trimmed = Objects.requireNonNull(newTitle, "newTitle").strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("title must be 1-" + MAX_TITLE_LENGTH + " characters");
        }
        this.title = trimmed;
    }

    /** Hides the chat from the Agent. Retained, never erased; deleting twice keeps the first moment. */
    public void delete(Instant now) {
        if (deletedAt == null) {
            this.deletedAt = Objects.requireNonNull(now, "now");
        }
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

    public String title() {
        return title;
    }

    public boolean isDefault() {
        return defaultChat;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
