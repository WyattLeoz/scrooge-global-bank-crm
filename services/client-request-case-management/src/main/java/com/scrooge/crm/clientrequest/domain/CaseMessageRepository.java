package com.scrooge.crm.clientrequest.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CaseMessageRepository extends JpaRepository<CaseMessage, UUID> {

    boolean existsByGmailMessageId(String gmailMessageId);

    List<CaseMessage> findByCaseIdOrderByOccurredAtAsc(UUID caseId);

    Optional<CaseMessage> findFirstByCaseIdAndDirectionOrderByOccurredAtDesc(UUID caseId, CaseMessage.Direction direction);

    /** Each case's most recent email in either direction; cases with no email are absent. */
    @Query("select m from CaseMessage m where m.caseId in :caseIds"
        + " and m.occurredAt = (select max(n.occurredAt) from CaseMessage n where n.caseId = m.caseId)")
    List<CaseMessage> findLatestByCaseIdIn(@Param("caseIds") Collection<UUID> caseIds);
}
