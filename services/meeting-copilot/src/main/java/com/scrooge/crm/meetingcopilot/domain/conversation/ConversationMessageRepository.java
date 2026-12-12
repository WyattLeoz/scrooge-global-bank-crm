package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConversationMessageRepository extends JpaRepository<ConversationMessage, UUID> {

    /** A conversation's messages in turn order - backs both history reads and the chat history sent to the model. */
    List<ConversationMessage> findByConversationIdOrderByOrdinalAsc(UUID conversationId);

    /**
     * How many messages each of these chats holds, in one query. Chats with none are absent from the result.
     * Backs the chat list without a query per chat.
     */
    @Query("select new com.scrooge.crm.meetingcopilot.domain.conversation.ChatMessageCount(m.conversationId, count(m)) "
            + "from ConversationMessage m where m.conversationId in :conversationIds group by m.conversationId")
    List<ChatMessageCount> countByConversationIds(@Param("conversationIds") Collection<UUID> conversationIds);

    /** The newest message of each of these chats, in one query - the chat list's one-line preview. */
    @Query("select m from ConversationMessage m where m.conversationId in :conversationIds "
            + "and m.ordinal = (select max(latest.ordinal) from ConversationMessage latest where latest.conversationId = m.conversationId)")
    List<ConversationMessage> findLatestByConversationIds(@Param("conversationIds") Collection<UUID> conversationIds);
}
