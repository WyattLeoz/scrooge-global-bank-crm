package com.scrooge.crm.clientrequest.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseMessageRepository extends JpaRepository<CaseMessage, UUID> {

    boolean existsByGmailMessageId(String gmailMessageId);

    List<CaseMessage> findByCaseIdOrderByOccurredAtAsc(UUID caseId);

    Optional<CaseMessage> findFirstByCaseIdAndDirectionOrderByOccurredAtDesc(UUID caseId, CaseMessage.Direction direction);
}
