package com.scrooge.crm.engagementoutreach.api.dto;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/** {@code {items, page}}, as client-management's paged responses. */
public record PageResponse<T>(List<T> items, PageMetadata page) {

    public static <S, T> PageResponse<T> of(Page<S> page, Function<S, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(), PageMetadata.from(page));
    }
}
