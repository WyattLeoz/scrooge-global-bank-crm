package com.scrooge.crm.clientrequest.domain;

import com.scrooge.crm.clientrequest.domain.priority.PriorityMatch;
import java.util.Set;

/**
 * @param requirementsOutstanding true while any checklist item is still pending
 * @param priority the first of the agent's priority rules the case matches; null when none does, the case is
 *                 closed, or an administrator is reading
 */
public record CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding,
                       PriorityMatch priority) {

    public CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding) {
        this(requestCase, flaggedByMe, nextStatuses, requirementsOutstanding, null);
    }
}
