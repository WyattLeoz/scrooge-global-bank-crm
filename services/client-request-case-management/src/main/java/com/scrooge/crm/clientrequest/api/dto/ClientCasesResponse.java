package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseDeadlines;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.time.Instant;
import java.util.List;

/**
 * The agent's cases by client, for Follow-ups: open ones carry a warning on the client, and recently completed ones bring
 * a check-in. Only what those need; no details or email text. {@code handedOver} marks a check-in on a case the client's
 * previous agent completed: the new agent can't open that case.
 */
public record ClientCasesResponse(List<OpenCase> open, List<CompletedCase> completed) {

    public record OpenCase(String caseNumber, String clientRef, String clientName, RequestCategory category, CaseStatus status,
                           Instant dueAt, CaseDeadlines.State deadline) {
    }

    public record CompletedCase(String caseNumber, String clientRef, String clientName, RequestCategory category, Instant completedAt,
                                boolean handedOver) {
    }

    public static ClientCasesResponse from(CaseService.ClientCases cases) {
        return new ClientCasesResponse(
            cases.open().stream().map(v -> {
                RequestCase c = v.requestCase();
                return new OpenCase(c.caseNumber(), c.clientRef(), c.clientName(), c.category(), c.status(), c.dueAt(), v.deadline());
            }).toList(),
            cases.completed().stream().map(done -> {
                RequestCase c = done.requestCase();
                return new CompletedCase(c.caseNumber(), c.clientRef(), c.clientName(), c.category(), done.completedAt(), done.handedOver());
            }).toList());
    }
}
