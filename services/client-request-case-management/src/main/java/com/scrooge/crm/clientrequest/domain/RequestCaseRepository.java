package com.scrooge.crm.clientrequest.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface RequestCaseRepository extends JpaRepository<RequestCase, UUID>, JpaSpecificationExecutor<RequestCase> {

    Optional<RequestCase> findByCaseNumber(String caseNumber);

    List<RequestCase> findTop10ByClientRefAndIdNotOrderByCreatedAtDesc(String clientRef, UUID id);

    /** Up to 10 of this agent's other cases for the client, newest first. */
    List<RequestCase> findTop10ByClientRefAndAssignedUserIdAndIdNotOrderByCreatedAtDesc(String clientRef, UUID assignedUserId, UUID id);

    /** The most recent case of this agent's in a Gmail thread that is not closed. */
    Optional<RequestCase> findFirstByAssignedUserIdAndSourceThreadIdAndStatusNotInOrderByCreatedAtDesc(
        UUID assignedUserId, String sourceThreadId, Collection<CaseStatus> closed);

    @Query(value = "select nextval('client_request.case_number_seq')", nativeQuery = true)
    long nextCaseSequence();
}
