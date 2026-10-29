package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.priority.PriorityMatch;
import com.scrooge.crm.clientrequest.domain.CaseSource;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CaseResponse(
    String caseNumber,
    RequestCategory category,
    String clientName,
    String clientRef,
    String details,
    CaseStatus status,
    boolean flaggedByMe,
    String assignedAgentId,
    /** The assigned agent's User Management id, for looking up their name; null until linked. */
    UUID assignedUserId,
    List<CaseStatus> nextStatuses,
    Long version,
    Instant createdAt,
    Instant updatedAt,
    CaseSource source,
    String clientEmail,
    String subject,
    Instant receivedAt,
    String classifiedBy,
    Double classificationConfidence,
    String classificationReason,
    boolean categoryNeedsReview,
    boolean requirementsOutstanding,
    /** True when Send reply can email the client in their thread; otherwise the agent copies the reply. */
    boolean replyByEmail,
    /** The first of the agent's priority rules the case matches, and why; null when none does or it is closed. */
    PriorityMatch priority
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
            c.assignedUserId(),
            view.nextStatuses().stream().sorted().toList(),
            c.version(),
            c.createdAt(),
            c.updatedAt(),
            c.source(),
            c.clientEmail(),
            c.subject(),
            c.receivedAt(),
            c.classifiedBy(),
            c.classificationConfidence(),
            c.classificationReason(),
            c.categoryNeedsReview(),
            view.requirementsOutstanding(),
            c.repliesByEmail(),
            view.priority()
        );
    }
}
