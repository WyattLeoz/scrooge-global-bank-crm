package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import java.time.Instant;
import java.util.UUID;

/** One generated document. Never the {@link GeneratedDocument} entity itself over HTTP. */
public record GeneratedDocumentResponse(
        UUID id, UUID meetingId, UUID packId, DocumentKind kind, DocumentStatus status,
        int version, String body, Instant createdAt, Instant updatedAt) {

    public static GeneratedDocumentResponse from(GeneratedDocument document) {
        return new GeneratedDocumentResponse(
                document.id(), document.meetingId(), document.packId(), document.kind(), document.status(),
                document.version(), document.body(), document.createdAt(), document.updatedAt());
    }
}
