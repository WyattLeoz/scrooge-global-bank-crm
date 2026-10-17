package com.scrooge.crm.clientrequest.domain;

import java.util.Set;

/** @param requirementsOutstanding true while any checklist item is still pending */
public record CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding) {
}
