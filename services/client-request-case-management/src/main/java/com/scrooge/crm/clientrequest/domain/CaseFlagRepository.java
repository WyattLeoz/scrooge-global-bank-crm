package com.scrooge.crm.clientrequest.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseFlagRepository extends JpaRepository<CaseFlag, UUID> {

    boolean existsByCaseIdAndAgentId(UUID caseId, String agentId);

    long deleteByCaseIdAndAgentId(UUID caseId, String agentId);

    List<CaseFlag> findByAgentIdAndCaseIdIn(String agentId, Collection<UUID> caseIds);
}