package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationMessageRepository extends JpaRepository<ConversationMessage, UUID> {

    /** A conversation's messages in turn order - backs both history reads and the chat history sent to the model. */
    List<ConversationMessage> findByConversationIdOrderByOrdinalAsc(UUID conversationId);
}
