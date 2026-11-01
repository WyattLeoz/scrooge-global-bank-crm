package com.scrooge.crm.clientrequest.domain.memory;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetingDebriefRepository extends JpaRepository<MeetingDebrief, UUID> {

    List<MeetingDebrief> findByAgentIdAndEventIdIn(String agentId, Collection<String> eventIds);

    boolean existsByAgentIdAndEventIdAndClientId(String agentId, String eventId, String clientId);
}
