package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import java.time.Instant;
import java.util.UUID;

/** One traced source behind a generated document (invariant 3). */
public record SourceReferenceResponse(
        UUID id, UUID documentId, SourceKind sourceKind, String sourceRef, Instant occurredAt, String title, String sourceUrl) {

    public static SourceReferenceResponse from(SourceReference reference) {
        return new SourceReferenceResponse(reference.id(), reference.documentId(), reference.sourceKind(),
                reference.sourceRef(), reference.occurredAt(), reference.title(), reference.sourceUrl());
    }
}
