package com.scrooge.crm.clientmanagement.api.dto;

import java.time.Instant;
import java.util.UUID;

public record ClientDocumentResponse(
    UUID id,
    UUID clientId,
    String documentType,
    String filename,
    String mimeType,
    long sizeBytes,
    String status,
    String downloadUrl,
    String extractionJson,
    String checkResultsJson,
    Instant uploadedAt
) {
}
