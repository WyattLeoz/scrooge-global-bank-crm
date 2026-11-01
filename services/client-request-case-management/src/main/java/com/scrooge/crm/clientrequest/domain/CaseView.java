package com.scrooge.crm.clientrequest.domain;

import com.scrooge.crm.clientrequest.domain.priority.PriorityMatch;
import java.util.Set;

/**
 * @param requirementsOutstanding true while any checklist item is still pending
 * @param priority the first of the agent's priority rules the case matches; null when none does, the case is
 *                 closed, or an administrator is reading
 * @param deadline how the case stands against its deadline; null when it is closed or has none
 */
public record CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding,
                       PriorityMatch priority, CaseDeadlines.State deadline) {

    public CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding,
                    PriorityMatch priority) {
        this(requestCase, flaggedByMe, nextStatuses, requirementsOutstanding, priority, null);
    }

    public CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses, boolean requirementsOutstanding) {
        this(requestCase, flaggedByMe, nextStatuses, requirementsOutstanding, null, null);
    }
}
