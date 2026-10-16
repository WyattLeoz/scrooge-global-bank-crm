package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.time.Instant;
import java.util.List;

public record CaseResponse(
    String caseNumber,
    RequestCategory category,
    String clientName,
    String clientRef,
    String details,
    CaseStatus status,
    boolean flaggedByMe,
    String assignedAgentId,
    List<CaseStatus> nextStatuses,
    Long version,
    Instant createdAt,
    Instant updatedAt
) {

    public static CaseResponse from(CaseView view) {
        RequestCase c = view.requestCase();
        return new CaseResponse(
            c.caseNumber(),
            c.category(),
            c.clientName(),
            c.clientRef(),
            c.details(),
            c.status(),
            view.flaggedByMe(),
            c.assignedAgentId(),
            List.copyOf(view.nextStatuses()),
            c.version(),
            c.createdAt(),
            c.updatedAt()
        );
    }
}