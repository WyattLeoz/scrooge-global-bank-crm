package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetingConversationRepository extends JpaRepository<MeetingConversation, UUID> {

    /** One conversation per meeting - serves both lazy-create-on-first-message and history reads. */
    Optional<MeetingConversation> findByMeetingId(UUID meetingId);
}
