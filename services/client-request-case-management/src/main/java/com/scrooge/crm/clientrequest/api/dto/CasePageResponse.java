package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseView;
import java.util.List;
import org.springframework.data.domain.Page;

public record CasePageResponse(List<CaseResponse> items, PageMetadata page) {

    public static CasePageResponse from(Page<CaseView> page) {
        return new CasePageResponse(
            page.getContent().stream().map(CaseResponse::from).toList(),
            new PageMetadata(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages())
        );
    }
}