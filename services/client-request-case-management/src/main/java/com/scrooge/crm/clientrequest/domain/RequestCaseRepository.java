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

    /** The rule of {@link RequestCase#assignedTo}, for queries. A null userId matches by subject only. */
    String ASSIGNED_TO = "(c.assignedUserId = :userId or (c.assignedUserId is null and c.assignedAgentId = :agentId))";

    /** Up to 10 of this agent's other cases for the client, newest first. */
    @Query("select c from RequestCase c where c.clientRef = :clientRef and c.id <> :id and " + ASSIGNED_TO
        + " order by c.createdAt desc limit 10")
    List<RequestCase> findOtherCasesForClient(@Param("clientRef") String clientRef, @Param("agentId") String agentId,
                                              @Param("userId") UUID userId, @Param("id") UUID id);

    /** The most recent case of this agent's in a Gmail thread that is not closed. */
    @Query("select c from RequestCase c where c.sourceThreadId = :threadId and c.status not in :closed and " + ASSIGNED_TO
        + " order by c.createdAt desc limit 1")
    Optional<RequestCase> findOpenCaseInThread(@Param("agentId") String agentId, @Param("userId") UUID userId,
                                               @Param("threadId") String threadId, @Param("closed") Collection<CaseStatus> closed);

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
