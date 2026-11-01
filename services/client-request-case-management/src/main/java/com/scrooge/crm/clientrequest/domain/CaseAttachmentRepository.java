package com.scrooge.crm.clientrequest.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CaseAttachmentRepository extends JpaRepository<CaseAttachment, UUID> {

    List<CaseAttachment> findByCaseIdOrderByReceivedAtAsc(UUID caseId);

    Optional<CaseAttachment> findByIdAndCaseId(UUID id, UUID caseId);

    List<CaseAttachment> findByGmailMessageId(String gmailMessageId);

    /** Moves a merged case's attachments, and so their readings, to the case it was merged into. Returns how many moved. */
    @Modifying(flushAutomatically = true)
    @Query(value = "update client_request.case_attachment set case_id = :to where case_id = :from", nativeQuery = true)
    int moveToCase(@Param("from") UUID from, @Param("to") UUID to);
}
