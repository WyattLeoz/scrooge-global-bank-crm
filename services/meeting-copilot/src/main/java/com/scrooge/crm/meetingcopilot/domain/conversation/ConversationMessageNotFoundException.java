package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.UUID;

/**
 * No message with this ID exists in this meeting's conversation, or it is not
 * an {@link MessageRole#ASSISTANT} reply - only an assistant reply can be
 * promoted to a document; an agent's own turn has nothing to promote.
 */
public class ConversationMessageNotFoundException extends RuntimeException {

    private final UUID messageId;

    public ConversationMessageNotFoundException(UUID messageId) {
        super("no assistant message in this meeting's conversation: " + messageId);
        this.messageId = messageId;
    }

    public UUID messageId() {
        return messageId;
    }
}
