package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import java.util.List;
import java.util.UUID;

/** One generation run's documents, grouped by pack ID. */
public record MeetingPackResponse(UUID packId, UUID meetingId, List<GeneratedDocumentResponse> documents) {

    public static MeetingPackResponse from(UUID packId, UUID meetingId, List<GeneratedDocument> documents) {
        return new MeetingPackResponse(packId, meetingId, documents.stream().map(GeneratedDocumentResponse::from).toList());
    }
}
