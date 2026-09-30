package com.scrooge.crm.meetingcopilot.domain.meeting;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetingRepository extends JpaRepository<Meeting, UUID> {

    /** Upcoming meetings for one Agent, earliest first - serves GET /api/v1/meetings. */
    List<Meeting> findByAgentIdAndScheduledStartAfterOrderByScheduledStartAsc(UUID agentId, Instant after);

    /** Every meeting linking this Agent and client - backs the Phase 4 stub {@code AgentClientAccessPort}. */
    List<Meeting> findByAgentIdAndClientId(UUID agentId, UUID clientId);
}
