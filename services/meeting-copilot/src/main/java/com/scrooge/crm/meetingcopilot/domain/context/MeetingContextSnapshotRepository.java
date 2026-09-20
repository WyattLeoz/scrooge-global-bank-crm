package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetingContextSnapshotRepository extends JpaRepository<MeetingContextSnapshot, UUID> {

    /** The newest snapshot for a meeting - serves GET .../context-snapshots/latest. */
    Optional<MeetingContextSnapshot> findFirstByMeetingIdOrderByBuiltAtDesc(UUID meetingId);

    List<MeetingContextSnapshot> findByMeetingIdOrderByBuiltAtDesc(UUID meetingId);
}
