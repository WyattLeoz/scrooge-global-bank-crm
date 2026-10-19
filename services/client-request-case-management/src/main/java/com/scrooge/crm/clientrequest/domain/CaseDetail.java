package com.scrooge.crm.clientrequest.domain;

import com.scrooge.crm.clientrequest.domain.documents.AttachmentReading;
import java.util.List;

public record CaseDetail(
    CaseView view,
    List<CaseEvent> timeline,
    List<CaseRequirement> requirements,
    List<CaseMessage> messages,
    List<CaseAttachment> attachments,
    List<AttachmentReading> readings
) {
}
