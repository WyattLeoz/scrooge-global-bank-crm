package com.scrooge.crm.clientrequest.domain.meetings;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetingSourceConnectionRepository extends JpaRepository<MeetingSourceConnection, UUID> {

    Optional<MeetingSourceConnection> findByAgentIdAndProviderAndDisconnectedAtIsNull(String agentId, String provider);
}
