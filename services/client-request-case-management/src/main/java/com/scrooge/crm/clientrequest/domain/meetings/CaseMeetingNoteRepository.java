package com.scrooge.crm.clientrequest.domain.meetings;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseMeetingNoteRepository extends JpaRepository<CaseMeetingNote, UUID> {

    List<CaseMeetingNote> findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(UUID caseId);

    Optional<CaseMeetingNote> findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(UUID caseId, String externalMeetingId);

    Optional<CaseMeetingNote> findByIdAndCaseIdAndRemovedAtIsNull(UUID id, UUID caseId);
}
