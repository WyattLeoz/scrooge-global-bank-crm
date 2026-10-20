package com.scrooge.crm.clientmanagement.domain.transaction;

import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;

/**
 * Transaction-history filter as a Criteria predicate. Building the predicate in Java avoids binding
 * untyped null parameters, which a PostgreSQL {@code ? IS NULL} comparison cannot type-infer, while
 * applying the optional filters only when they are present.
 */
public final class TransactionHistorySpecification {

    private TransactionHistorySpecification() {
    }

    public static Specification<BankTransaction> forClient(
        UUID clientId,
        String legalEntityId,
        TransactionFilter filter
    ) {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        return scope(legalEntityId, filter)
            .and((root, query, cb) -> cb.equal(root.get("clientId"), clientId));
    }

    public static Specification<BankTransaction> forAccount(
        UUID accountId,
        UUID clientId,
        String legalEntityId,
        TransactionFilter filter
    ) {
        if (accountId == null || clientId == null) {
            throw new IllegalArgumentException("accountId and clientId are required");
        }
        return scope(legalEntityId, filter)
            .and((root, query, cb) -> cb.equal(root.get("accountId"), accountId))
            .and((root, query, cb) -> cb.equal(root.get("clientId"), clientId));
    }

    private static Specification<BankTransaction> scope(String legalEntityId, TransactionFilter filter) {
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }
        TransactionFilter effective = filter != null ? filter : TransactionFilter.none();
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("legalEntityId"), legalEntityId));
            if (effective.status() != null) {
                predicates.add(cb.equal(root.get("status"), effective.status()));
            }
            if (effective.type() != null) {
                predicates.add(cb.equal(root.get("type"), effective.type()));
            }
            if (effective.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), effective.from()));
            }
            if (effective.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("occurredAt"), effective.to()));
            }
            if (effective.transactionId() != null) {
                predicates.add(cb.equal(root.get("transactionId"), effective.transactionId()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
