package com.scrooge.crm.clientrequest.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReplyDraftUseRepository extends JpaRepository<ReplyDraftUse, UUID> {

    Optional<ReplyDraftUse> findFirstByCaseIdAndAgentIdAndSentAtIsNullOrderByDraftedAtDesc(UUID caseId, String agentId);

    List<ReplyDraftUse> findByCaseIdOrderByDraftedAtAsc(UUID caseId);
}
