package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Every finder here skips deleted chats: a deleted chat is hidden from the Agent. The one place that needs them
 * (naming the chat a saved document came from) uses the inherited {@code findAllById}.
 */
public interface MeetingConversationRepository extends JpaRepository<MeetingConversation, UUID> {

    /** The Agent's chat list: most recently active first, newest-created breaking a tie so the order never flickers. */
    List<MeetingConversation> findByMeetingIdAndDeletedAtIsNullOrderByLastMessageAtDescCreatedAtDesc(UUID meetingId);

    /** A chat addressed through its meeting, so another meeting's chat id resolves to nothing. */
    Optional<MeetingConversation> findByIdAndMeetingIdAndDeletedAtIsNull(UUID id, UUID meetingId);

    /** The chat the legacy {@code /conversation/messages} endpoints use. */
    Optional<MeetingConversation> findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(UUID meetingId);
}
