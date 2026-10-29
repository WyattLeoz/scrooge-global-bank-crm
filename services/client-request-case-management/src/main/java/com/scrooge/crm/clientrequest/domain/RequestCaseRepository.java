package com.scrooge.crm.clientrequest.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RequestCaseRepository extends JpaRepository<RequestCase, UUID>, JpaSpecificationExecutor<RequestCase> {

    Optional<RequestCase> findByCaseNumber(String caseNumber);

    List<RequestCase> findTop10ByClientRefAndIdNotOrderByCreatedAtDesc(String clientRef, UUID id);

    List<RequestCase> findTop10ByClientRefAndAssignedAgentIdAndIdNotOrderByCreatedAtDesc(String clientRef, String assignedAgentId, UUID id);

    /** The most recent case of this agent's in a Gmail thread that is not closed. */
    Optional<RequestCase> findFirstByAssignedAgentIdAndSourceThreadIdAndStatusNotInOrderByCreatedAtDesc(
        String assignedAgentId, String sourceThreadId, Collection<CaseStatus> closed);

    /**
     * Links an agent's older cases to their User Management id. A bulk update, so it leaves each case's version alone:
     * an agent's edit in flight is not refused because of it.
     */
    @Modifying
    @Query("update RequestCase c set c.assignedUserId = :userId where c.assignedAgentId = :agentId and c.assignedUserId is null")
    int linkAssignedUser(@Param("agentId") String agentId, @Param("userId") UUID userId);

    @Query(value = "select nextval('client_request.case_number_seq')", nativeQuery = true)
    long nextCaseSequence();
}
