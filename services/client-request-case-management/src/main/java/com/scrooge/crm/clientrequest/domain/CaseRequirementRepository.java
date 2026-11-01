package com.scrooge.crm.clientrequest.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CaseRequirementRepository extends JpaRepository<CaseRequirement, UUID> {

    List<CaseRequirement> findByCaseIdOrderByPositionAsc(UUID caseId);

    List<CaseRequirement> findByCaseIdInOrderByPositionAsc(Collection<UUID> caseIds);

    Optional<CaseRequirement> findByCaseIdAndCode(UUID caseId, RequirementCode code);

    boolean existsByCaseIdAndStatus(UUID caseId, RequirementStatus status);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CaseRequirement r where r.caseId = :caseId")
    void deleteByCaseId(UUID caseId);
}
