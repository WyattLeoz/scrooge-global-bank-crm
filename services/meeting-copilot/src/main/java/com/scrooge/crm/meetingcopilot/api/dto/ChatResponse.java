package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.ChatSummary;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import java.time.Instant;
import java.util.UUID;

/**
 * One chat as the history list shows it. Never the {@link MeetingConversation} entity over HTTP.
 * {@code updatedAt} is when the chat last had a message; {@code preview} is one line of the newest message
 * (empty for a chat with none).
 */
public record ChatResponse(UUID id, String title, Instant createdAt, Instant updatedAt, long messageCount, String preview) {

    public static ChatResponse from(ChatSummary summary) {
        MeetingConversation chat = summary.chat();
        return new ChatResponse(chat.id(), chat.title(), chat.createdAt(), chat.lastMessageAt(), summary.messageCount(), summary.preview());
    }
}
