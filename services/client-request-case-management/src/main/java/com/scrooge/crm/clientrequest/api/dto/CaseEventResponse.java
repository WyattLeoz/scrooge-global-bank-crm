package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseEvent;
import com.scrooge.crm.clientrequest.domain.CaseEventType;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import java.time.Instant;

public record CaseEventResponse(
    CaseEventType type,
    String actorId,
    CaseStatus fromStatus,
    CaseStatus toStatus,
    String note,
    Instant occurredAt
) {

    public static CaseEventResponse from(CaseEvent event) {
        return new CaseEventResponse(
            event.eventType(), event.actorId(), event.fromStatus(), event.toStatus(), event.note(), event.occurredAt());
    }
}