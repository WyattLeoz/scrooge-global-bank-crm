package com.scrooge.crm.clientrequest.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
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

    /** The most recent case of this agent's in a Gmail thread that was merged into another. */
    Optional<RequestCase> findFirstByAssignedUserIdAndSourceThreadIdAndMergedIntoIdNotNullOrderByCreatedAtDesc(
        UUID assignedUserId, String sourceThreadId);

    /** This agent's open cases for a client in one category, for spotting repeats. */
    List<RequestCase> findByAssignedUserIdAndClientRefAndCategoryAndStatusNotIn(
        UUID assignedUserId, String clientRef, RequestCategory category, Collection<CaseStatus> closed);

    /** This agent's open cases, soonest due first. */
    List<RequestCase> findByAssignedUserIdAndStatusNotInOrderByDueAtAsc(UUID assignedUserId, Collection<CaseStatus> closed);

    /**
     * Cases completed since then that this agent checks in on, with when each was completed, most recent first: their own,
     * unless the client has since moved to another agent, and those passed to them with a client they took over.
     */
    @Query("""
        select c, e.occurredAt from RequestCase c join CaseEvent e on e.caseId = c.id
        where ((c.assignedUserId = :userId and c.checkInUserId is null) or c.checkInUserId = :userId)
        and c.status = :completed and e.toStatus = :completed and e.occurredAt >= :since
        order by e.occurredAt desc""")
    List<Object[]> findCheckInsSince(UUID userId, CaseStatus completed, Instant since);

    /** This agent's cases in one category closed since then, with when each closed, most recent first; merged repeats left out. */
    @Query("""
        select c, e.occurredAt from RequestCase c join CaseEvent e on e.caseId = c.id
        where c.assignedUserId = :userId and c.category = :category and c.mergedIntoId is null
        and c.status in :closed and e.toStatus = c.status and e.occurredAt >= :since
        order by e.occurredAt desc""")
    List<Object[]> findClosedSince(UUID userId, RequestCategory category, Collection<CaseStatus> closed, Instant since, Pageable page);

    @Query(value = "select nextval('client_request.case_number_seq')", nativeQuery = true)
    long nextCaseSequence();
}
