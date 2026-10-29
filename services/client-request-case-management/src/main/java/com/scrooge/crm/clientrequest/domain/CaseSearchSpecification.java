package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;

public final class CaseSearchSpecification {

    private CaseSearchSpecification() {
    }

    public static Specification<RequestCase> forClients(java.util.Set<String> clientIds, CaseStatus status, RequestCategory category) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(clientIds.isEmpty() ? cb.disjunction() : root.get("clientRef").in(clientIds));
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (category != null) predicates.add(cb.equal(root.get("category"), category));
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
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}