package com.scrooge.crm.meetingcopilot.domain.audit;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CopilotEventRepository extends JpaRepository<CopilotEvent, UUID> {

    List<CopilotEvent> findByMeetingIdOrderByOccurredAtAsc(UUID meetingId);
}
