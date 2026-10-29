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

    /** @param userId the agent's User Management id; null for the local header sign-in, which matches by subject only */
    public static Specification<RequestCase> forAgent(
        String agentId,
        UUID userId,
        CaseStatus status,
        RequestCategory category,
        boolean flaggedOnly
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            // The rule of RequestCase.assignedTo.
            Predicate bySubject = cb.and(cb.isNull(root.get("assignedUserId")), cb.equal(root.get("assignedAgentId"), agentId));
            predicates.add(userId == null ? bySubject : cb.or(cb.equal(root.get("assignedUserId"), userId), bySubject));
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