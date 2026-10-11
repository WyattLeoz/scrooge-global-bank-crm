package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.UUID;

/** The row of {@link ConversationMessageRepository#countByConversationIds}: how many messages one chat holds. */
public record ChatMessageCount(UUID conversationId, long messages) {
}
