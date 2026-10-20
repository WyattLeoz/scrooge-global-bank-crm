package com.scrooge.crm.clientmanagement.domain.transaction;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * The only supported transaction-history sort: {@code occurredAt} with an optional {@code asc} or
 * {@code desc} direction (default {@code occurredAt,desc}). Ordering always adds a deterministic
 * secondary sort by {@code transactionId}, so equal occurrence instants never produce an unstable
 * page boundary. An unsupported field or direction is rejected so the API can return a stable
 * {@code 400}.
 */
public record TransactionSort(Sort.Direction direction) {

    public static final String FIELD = "occurredAt";
    public static final String SECONDARY_FIELD = "transactionId";

    public TransactionSort {
        if (direction == null) {
            throw new IllegalArgumentException("sort direction is required");
        }
    }

    public static TransactionSort defaultSort() {
        return new TransactionSort(Sort.Direction.DESC);
    }

    public static TransactionSort parse(String value) {
        if (value == null || value.isBlank()) {
            return defaultSort();
        }
        String[] parts = value.split(",", -1);
        if (parts.length > 2) {
            throw new IllegalArgumentException("Unsupported sort: " + value);
        }
        if (!FIELD.equals(parts[0].trim())) {
            throw new IllegalArgumentException("Unsupported sort field: " + parts[0].trim());
        }
        if (parts.length == 1 || parts[1].isBlank()) {
            return defaultSort();
        }
        return switch (parts[1].trim().toLowerCase()) {
            case "asc" -> new TransactionSort(Sort.Direction.ASC);
            case "desc" -> new TransactionSort(Sort.Direction.DESC);
            default -> throw new IllegalArgumentException("Unsupported sort direction: " + parts[1].trim());
        };
    }

    public Sort toSort() {
        return Sort.by(direction, FIELD).and(Sort.by(direction, SECONDARY_FIELD));
    }

    public Pageable toPageable(int page, int size) {
        return org.springframework.data.domain.PageRequest.of(page, size, toSort());
    }
}
