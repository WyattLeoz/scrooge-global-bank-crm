package com.scrooge.crm.clientmanagement.domain.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClientDocumentTest {

    @Test
    @DisplayName("ClientDocument holds file metadata and can update extraction and check results")
    void clientDocumentLifecycle() {
        UUID id = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Instant uploadedAt = Instant.parse("2026-10-27T10:00:00Z");

        ClientDocument document = new ClientDocument(
            id,
            clientId,
            "NRIC_FRONT",
            "nric.jpg",
            "image/jpeg",
            204800L,
            "clients/" + clientId + "/documents/" + id + ".jpg",
            "PENDING",
            uploadedAt
        );

        assertThat(document.getId()).isEqualTo(id);
        assertThat(document.getClientId()).isEqualTo(clientId);
        assertThat(document.getDocumentType()).isEqualTo("NRIC_FRONT");
        assertThat(document.getFilename()).isEqualTo("nric.jpg");
        assertThat(document.getMimeType()).isEqualTo("image/jpeg");
        assertThat(document.getSizeBytes()).isEqualTo(204800L);
        assertThat(document.getStoredS3Key()).isEqualTo("clients/" + clientId + "/documents/" + id + ".jpg");
        assertThat(document.getStatus()).isEqualTo("PENDING");
        assertThat(document.getUploadedAt()).isEqualTo(uploadedAt);
        assertThat(document.getExtractionJson()).isNull();
        assertThat(document.getCheckResultsJson()).isNull();

        document.updateStatus("READ");
        document.updateExtractionJson("{\"name\": \"John Doe\"}");
        document.updateCheckResultsJson("{\"faceMatch\": true}");

        assertThat(document.getStatus()).isEqualTo("READ");
        assertThat(document.getExtractionJson()).isEqualTo("{\"name\": \"John Doe\"}");
        assertThat(document.getCheckResultsJson()).isEqualTo("{\"faceMatch\": true}");
    }

    @Test
    @DisplayName("ClientDocument supports ClientDocumentStatus and can be marked REJECTED")
    void clientDocumentStatusRejection() {
        ClientDocument document = new ClientDocument(
            UUID.randomUUID(), UUID.randomUUID(), "ID_DOCUMENT",
            "nric.pdf", "application/pdf", 1024L, "s3/key", "PENDING", Instant.now()
        );
        assertThat(document.status()).isEqualTo("PENDING");
        document.updateStatus(ClientDocumentStatus.READ);
        assertThat(document.status()).isEqualTo("READ");
        document.markRejected();
        assertThat(document.status()).isEqualTo("REJECTED");
    }
}
