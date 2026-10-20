package com.scrooge.crm.clientmanagement.domain.client;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

public class ClientSearchSpecification implements Specification<Client> {

    private final String legalEntityId;
    private final String owningAgentId;
    private final ClientSearchCriteria criteria;

    public ClientSearchSpecification(String legalEntityId, String owningAgentId, ClientSearchCriteria criteria) {
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }
        if (owningAgentId != null && owningAgentId.isBlank()) {
            throw new IllegalArgumentException("owningAgentId is required");
        }
        this.legalEntityId = legalEntityId;
        this.owningAgentId = owningAgentId;
        this.criteria = criteria != null ? criteria : ClientSearchCriteria.empty();
    }

    @Override
    public Predicate toPredicate(Root<Client> root, CriteriaQuery<?> query, CriteriaBuilder cb) {
        List<Predicate> predicates = new ArrayList<>();

        // Entity isolation always applies; administrator reads may span owners.
        predicates.add(cb.equal(root.get("legalEntityId"), legalEntityId));
        if (owningAgentId != null) predicates.add(cb.equal(root.get("owningAgentId"), owningAgentId));

        // Lifecycle filter (exclude soft-deleted by default)
        if (criteria.lifecycle() != null) {
            predicates.add(cb.equal(root.get("lifecycle"), criteria.lifecycle()));
        } else {
            predicates.add(cb.notEqual(root.get("lifecycle"), ClientLifecycle.DELETED));
        }

        // Verification status filter
        if (criteria.verificationStatus() != null) {
            predicates.add(cb.equal(root.get("verificationStatus"), criteria.verificationStatus()));
        }

        // Permitted search fields: firstName, lastName, fullName, email, phone
        if (criteria.search() != null && !criteria.search().isBlank()) {
            String term = criteria.search().toLowerCase();
            String pattern = "%" + escapeLike(term) + "%";

            Predicate matchFirstName = cb.like(cb.lower(root.get("firstName")), pattern, '\\');
            Predicate matchLastName = cb.like(cb.lower(root.get("lastName")), pattern, '\\');
            Expression<String> fullName = cb.concat(cb.concat(cb.lower(root.get("firstName")), " "), cb.lower(root.get("lastName")));
            Predicate matchFullName = cb.like(fullName, pattern, '\\');
            Predicate matchEmail = cb.like(cb.lower(root.get("emailNormalized")), pattern, '\\');
            Predicate matchPhone = cb.like(cb.lower(root.get("phoneCanonical")), pattern, '\\');

            predicates.add(cb.or(matchFirstName, matchLastName, matchFullName, matchEmail, matchPhone));
        }

        return cb.and(predicates.toArray(new Predicate[0]));
    }

    private static String escapeLike(String input) {
        return input
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    }
}
