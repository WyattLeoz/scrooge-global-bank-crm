package com.scrooge.crm.clientrequest.domain.meetings;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CaseMeetingNoteRepository extends JpaRepository<CaseMeetingNote, UUID> {

    List<CaseMeetingNote> findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(UUID caseId);

    Optional<CaseMeetingNote> findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(UUID caseId, String externalMeetingId);

    Optional<CaseMeetingNote> findByIdAndCaseIdAndRemovedAtIsNull(UUID id, UUID caseId);

    /**
     * Moves a merged case's meeting notes to the case it was merged into, except a meeting that case already has a note of.
     * Returns how many moved.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
        update client_request.case_meeting_note set case_id = :to
        where case_id = :from and removed_at is null and external_meeting_id not in (
            select external_meeting_id from client_request.case_meeting_note where case_id = :to and removed_at is null)""",
        nativeQuery = true)
    int moveToCase(@Param("from") UUID from, @Param("to") UUID to);
}
