package com.scrooge.crm.clientrequest.domain.priority;

import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import java.time.Instant;

/**
 * What rules are checked against: the case, its latest email in either direction (null for a case entered by
 * hand), whether the agent flagged it, and the time of checking.
 */
public record CaseFacts(RequestCase requestCase, CaseMessage latest, boolean flagged, Instant now) {

    /** The words rules look for: the subject, the request, and the client's latest email if it came later. */
    public String text() {
        StringBuilder text = new StringBuilder();
        if (requestCase.subject() != null) text.append(requestCase.subject()).append('\n');
        text.append(requestCase.details());
        if (latest != null && latest.direction() == CaseMessage.Direction.INBOUND) {
            text.append('\n').append(latest.subject() == null ? "" : latest.subject()).append('\n').append(latest.bodyText());
        }
        return text.toString();
    }

}
