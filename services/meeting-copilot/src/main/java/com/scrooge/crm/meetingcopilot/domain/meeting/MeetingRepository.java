package com.scrooge.crm.meetingcopilot.domain.meeting;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MeetingRepository extends JpaRepository<Meeting, UUID> {

    /**
     * One Agent's meetings still to come, then every prep workspace (which has
     * no real time) - serves GET /api/v1/meetings. Scheduled meetings are
     * earliest first, ahead of the workspaces, as the UI lists them.
     */
    @Query("select m from Meeting m where m.agentId = :agentId and (m.prepOnly = true or m.scheduledStart > :after) "
            + "order by m.prepOnly asc, m.scheduledStart asc")
    List<Meeting> findUpcomingOrPrepByAgentId(@Param("agentId") UUID agentId, @Param("after") Instant after);

    @Query("select m from Meeting m where m.clientId in :clientIds and (m.prepOnly = true or m.scheduledStart > :after) "
            + "order by m.prepOnly asc, m.scheduledStart asc")
    List<Meeting> findUpcomingOrPrepByClientIds(@Param("clientIds") List<UUID> clientIds, @Param("after") Instant after);

    /** The one prep workspace this Agent has open for this client, if any (see {@code uq_meeting_prep_workspace}). */
    Optional<Meeting> findByAgentIdAndClientIdAndPrepOnlyTrue(UUID agentId, UUID clientId);
}
