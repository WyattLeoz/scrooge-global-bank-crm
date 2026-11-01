package com.scrooge.crm.clientrequest.domain;

import com.scrooge.crm.clientrequest.domain.documents.AttachmentReading;
import java.util.List;

/**
 * @param repeatOf   the earlier open case this one looks like a repeat of, for its agent to merge or dismiss; null otherwise
 * @param mergedInto the number of the case this one was merged into; null unless it was
 */
public record CaseDetail(
    CaseView view,
    List<CaseEvent> timeline,
    List<CaseRequirement> requirements,
    List<CaseMessage> messages,
    List<CaseAttachment> attachments,
    List<AttachmentReading> readings,
    RepeatCases.Suggestion repeatOf,
    String mergedInto
) {

    public CaseDetail(CaseView view, List<CaseEvent> timeline, List<CaseRequirement> requirements, List<CaseMessage> messages,
                      List<CaseAttachment> attachments, List<AttachmentReading> readings) {
        this(view, timeline, requirements, messages, attachments, readings, null, null);
    }
}
