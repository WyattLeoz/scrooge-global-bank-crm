package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;

public final class CaseSearchSpecification {

    private CaseSearchSpecification() {
    }

    public static Specification<RequestCase> forClients(java.util.Set<String> clientIds, CaseStatus status, RequestCategory category) {
        return forClients(clientIds, status, category, null);
    }

    /** @param dueBy only open cases due by then, overdue ones included; null for any */
    public static Specification<RequestCase> forClients(java.util.Set<String> clientIds, CaseStatus status, RequestCategory category,
                                                        Instant dueBy) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(clientIds.isEmpty() ? cb.disjunction() : root.get("clientRef").in(clientIds));
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (category != null) predicates.add(cb.equal(root.get("category"), category));
            if (dueBy != null) predicates.add(dueBy(root, cb, dueBy));
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * @param userId  the agent's User Management id, which their cases are assigned by
     * @param agentId the agent's Cognito subject, which their flags are still kept by
     */
    public static Specification<RequestCase> forAgent(
        UUID userId,
        String agentId,
        CaseStatus status,
        RequestCategory category,
        boolean flaggedOnly
    ) {
        return forAgent(userId, agentId, status, category, flaggedOnly, null);
    }

    /** @param dueBy only open cases due by then, overdue ones included; null for any */
    public static Specification<RequestCase> forAgent(
        UUID userId,
        String agentId,
        CaseStatus status,
        RequestCategory category,
        boolean flaggedOnly,
        Instant dueBy
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("assignedUserId"), userId));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (flaggedOnly) {
                Subquery<UUID> flagged = query.subquery(UUID.class);
                Root<CaseFlag> flag = flagged.from(CaseFlag.class);
                flagged.select(flag.get("caseId")).where(
                    cb.equal(flag.get("caseId"), root.get("id")),
                    cb.equal(flag.get("agentId"), agentId)
                );
                predicates.add(cb.exists(flagged));
            }
            if (dueBy != null) {
                predicates.add(dueBy(root, cb, dueBy));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate dueBy(Root<RequestCase> root, jakarta.persistence.criteria.CriteriaBuilder cb, Instant dueBy) {
        return cb.and(cb.lessThanOrEqualTo(root.get("dueAt"), dueBy),
            cb.not(root.get("status").in(CaseStatus.REJECTED, CaseStatus.COMPLETED)));
    }
}