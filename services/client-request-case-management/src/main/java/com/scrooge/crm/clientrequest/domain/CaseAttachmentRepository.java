package com.scrooge.crm.clientrequest.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseAttachmentRepository extends JpaRepository<CaseAttachment, UUID> {

    List<CaseAttachment> findByCaseIdOrderByReceivedAtAsc(UUID caseId);

    Optional<CaseAttachment> findByIdAndCaseId(UUID id, UUID caseId);

    List<CaseAttachment> findByGmailMessageId(String gmailMessageId);
}
