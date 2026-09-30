package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import java.util.UUID;

/** One document's readiness, as shown in a meeting's detail view. */
public record DocumentReadinessResponse(UUID documentId, DocumentKind kind, DocumentStatus status, int version) {

    public static DocumentReadinessResponse from(GeneratedDocument document) {
        return new DocumentReadinessResponse(document.id(), document.kind(), document.status(), document.version());
    }
}
