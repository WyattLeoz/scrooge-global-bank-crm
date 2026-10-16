package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import java.util.List;

public record CaseDetailResponse(CaseResponse requestCase, List<CaseEventResponse> timeline) {

    public static CaseDetailResponse from(CaseDetail detail) {
        return new CaseDetailResponse(
            CaseResponse.from(detail.view()),
            detail.timeline().stream().map(CaseEventResponse::from).toList()
        );
    }
}