package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageContextCitationRepository extends JpaRepository<MessageContextCitation, UUID> {

    /** Every context item cited while producing one message - backs the per-reply source chips. */
    List<MessageContextCitation> findByMessageId(UUID messageId);
}
