package com.scrooge.crm.engagementoutreach.api.dto;

import org.springframework.data.domain.Page;

/** Zero-based page metadata, the same shape as client-management's. */
public record PageMetadata(int page, int size, long totalElements, int totalPages, boolean hasNext,
        boolean hasPrevious) {

    public static PageMetadata from(Page<?> page) {
        return new PageMetadata(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
                page.hasNext(), page.hasPrevious());
    }
}
