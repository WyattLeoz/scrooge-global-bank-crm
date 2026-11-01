package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RepeatCases;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.documents.AttachmentReading;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.domain.documents.DocumentType;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CaseDetailResponse(
    CaseResponse requestCase,
    List<CaseEventResponse> timeline,
    List<RequirementResponse> requirements,
    List<MessageResponse> messages,
    List<AttachmentResponse> attachments,
    /** The earlier open case this one looks like a repeat of, for its agent to merge or dismiss; null otherwise. */
    RepeatResponse repeatOf,
    /** The case this one was merged into as a repeat; null unless it was. */
    String mergedInto
) {


    public static CaseDetailResponse from(CaseDetail detail) {
        Map<UUID, AttachmentReading> readings = detail.readings().stream()
            .collect(Collectors.toMap(AttachmentReading::attachmentId, Function.identity()));
        return new CaseDetailResponse(
            CaseResponse.from(detail.view()),
            detail.timeline().stream().map(CaseEventResponse::from).toList(),
            detail.requirements().stream().map(RequirementResponse::from).toList(),
            detail.messages().stream().map(MessageResponse::from).toList(),
            detail.attachments().stream().map(a -> AttachmentResponse.from(a, readings.get(a.id()))).toList(),
            detail.repeatOf() == null ? null : RepeatResponse.from(detail.repeatOf()),
            detail.mergedInto()
        );
    }

    /** @param reasons why it looks like a repeat: same client and category, then what the two have in common */
    public record RepeatResponse(String caseNumber, CaseStatus status, Instant createdAt, String subject, List<String> reasons) {
        static RepeatResponse from(RepeatCases.Suggestion s) {
            RequestCase original = s.original();
            return new RepeatResponse(original.caseNumber(), original.status(), original.createdAt(), original.subject(), s.reasons());
        }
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

    public record AttachmentResponse(UUID id, String filename, String mimeType, long sizeBytes, Instant receivedAt, ReadingResponse reading) {
        static AttachmentResponse from(CaseAttachment a, AttachmentReading reading) {
            return new AttachmentResponse(a.id(), a.filename(), a.mimeType(), a.sizeBytes(), a.receivedAt(),
                reading == null ? null : ReadingResponse.from(reading));
        }
    }

    /** Whether an attachment was read and what kind of document it is; its checks come from /document-checks. */
    public record ReadingResponse(
        ReadingStatus status, DocumentKind kind, DocumentType documentType, RequirementCode suggestedRequirement, String suggestedLabel,
        String detail, Instant readAt, List<DocumentChecksResponse.Warning> warnings
    ) {
        static ReadingResponse from(AttachmentReading r) {
            RequirementCode suggested = r.suggestedRequirement();
            return new ReadingResponse(r.status(), r.kind(), r.documentType(), suggested, suggested == null ? null : suggested.label(),
                r.detail(), r.readAt(), DocumentChecksResponse.Warning.of(r.extraction().map(e -> e.warnings()).orElse(List.of())));
        }
    }
}
