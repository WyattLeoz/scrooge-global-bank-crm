package com.scrooge.crm.meetingcopilot.domain.generation;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GeneratedDocumentRepository extends JpaRepository<GeneratedDocument, UUID> {

    /** Every document in one generation run - serves GET .../meeting-packs/{packId}. */
    List<GeneratedDocument> findByPackId(UUID packId);

    List<GeneratedDocument> findByMeetingId(UUID meetingId);
}
