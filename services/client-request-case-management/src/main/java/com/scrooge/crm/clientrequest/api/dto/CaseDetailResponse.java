package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CaseDetailResponse(
    CaseResponse requestCase,
    List<CaseEventResponse> timeline,
    List<RequirementResponse> requirements,
    List<MessageResponse> messages,
    List<AttachmentResponse> attachments
) {

    public static CaseDetailResponse from(CaseDetail detail) {
        return new CaseDetailResponse(
            CaseResponse.from(detail.view()),
            detail.timeline().stream().map(CaseEventResponse::from).toList(),
            detail.requirements().stream().map(RequirementResponse::from).toList(),
            detail.messages().stream().map(MessageResponse::from).toList(),
            detail.attachments().stream().map(AttachmentResponse::from).toList()
        );
    }

    public record RequirementResponse(
        RequirementCode code, String label, String guidance, RequirementStatus status, UUID attachmentId,
        String note, String updatedBy, Instant updatedAt
    ) {
        static RequirementResponse from(CaseRequirement r) {
            return new RequirementResponse(r.code(), r.code().label(), r.code().guidance(), r.status(), r.attachmentId(),
                r.note(), r.updatedBy(), r.updatedAt());
        }
    }

    public record MessageResponse(
        UUID id, CaseMessage.Direction direction, String fromAddress, String toAddress, String subject, String body,
        Instant occurredAt, String sentBy
    ) {
        static MessageResponse from(CaseMessage m) {
            return new MessageResponse(m.id(), m.direction(), m.fromAddress(), m.toAddress(), m.subject(), m.bodyText(),
                m.occurredAt(), m.sentBy());
        }
    }

    public record AttachmentResponse(UUID id, String filename, String mimeType, long sizeBytes, Instant receivedAt) {
        static AttachmentResponse from(CaseAttachment a) {
            return new AttachmentResponse(a.id(), a.filename(), a.mimeType(), a.sizeBytes(), a.receivedAt());
        }
    }
}
