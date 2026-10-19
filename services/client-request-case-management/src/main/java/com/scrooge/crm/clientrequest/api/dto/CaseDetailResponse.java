package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.documents.AttachmentReading;
import com.scrooge.crm.clientrequest.domain.documents.DocumentType;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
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

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static CaseDetailResponse from(CaseDetail detail) {
        Map<UUID, AttachmentReading> readings = detail.readings().stream()
            .collect(Collectors.toMap(AttachmentReading::attachmentId, Function.identity()));
        return new CaseDetailResponse(
            CaseResponse.from(detail.view()),
            detail.timeline().stream().map(CaseEventResponse::from).toList(),
            detail.requirements().stream().map(RequirementResponse::from).toList(),
            detail.messages().stream().map(MessageResponse::from).toList(),
            detail.attachments().stream().map(a -> AttachmentResponse.from(a, readings.get(a.id()))).toList()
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

    public record AttachmentResponse(UUID id, String filename, String mimeType, long sizeBytes, Instant receivedAt, ReadingResponse reading) {
        static AttachmentResponse from(CaseAttachment a, AttachmentReading reading) {
            return new AttachmentResponse(a.id(), a.filename(), a.mimeType(), a.sizeBytes(), a.receivedAt(),
                reading == null ? null : ReadingResponse.from(reading));
        }
    }

    public record FieldResponse(String label, String value) {
    }

    /** What was read from an attachment. NRIC/FIN values are already masked. */
    public record ReadingResponse(
        ReadingStatus status, DocumentType documentType, RequirementCode suggestedRequirement, String suggestedLabel,
        List<FieldResponse> fields, String excerpt, String detail, Instant readAt
    ) {
        static ReadingResponse from(AttachmentReading r) {
            List<FieldResponse> fields;
            try {
                fields = JSON.readValue(r.fieldsJson(), new TypeReference<List<FieldResponse>>() { });
            } catch (RuntimeException e) {
                fields = List.of();
            }
            RequirementCode suggested = r.suggestedRequirement();
            return new ReadingResponse(r.status(), r.documentType(), suggested, suggested == null ? null : suggested.label(),
                fields, r.excerpt(), r.detail(), r.readAt());
        }
    }
}
