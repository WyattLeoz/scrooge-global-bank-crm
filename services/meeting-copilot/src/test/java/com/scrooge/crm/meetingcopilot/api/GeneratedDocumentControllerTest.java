package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExport;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportFailedException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
import com.scrooge.crm.meetingcopilot.domain.review.DocumentReviewService;
import com.scrooge.crm.meetingcopilot.domain.review.IllegalDocumentTransitionException;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Allow and deny coverage for every endpoint in {@link GeneratedDocumentController},
 * plus the AI boundary: no response here ever represents a client-facing send.
 */
@WebMvcTest(GeneratedDocumentController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = DocumentReviewService.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class GeneratedDocumentControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final DocumentReviewService reviews;

    GeneratedDocumentControllerTest(MockMvcTester mvc, DocumentReviewService reviews) {
        this.mvc = mvc;
        this.reviews = reviews;
    }

    private static GeneratedDocument document(DocumentStatus status) {
        return GeneratedDocument.generate(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), DocumentKind.MEETING_BRIEF, status, "body", NOW);
    }

    // --- GET /documents/{documentId} ---

    @Test
    void getSucceedsWhenAuthorized() {
        UUID documentId = UUID.randomUUID();
        when(reviews.get(AGENT_ID, documentId)).thenReturn(document(DocumentStatus.READY_FOR_REVIEW));

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId).with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void getIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        when(reviews.get(AGENT_ID, documentId)).thenThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID()));

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId).with(user(AGENT_ID.toString()))).hasStatus(403);
    }

    // --- PATCH /documents/{documentId} ---

    @Test
    void editSucceedsAndNeverReturnsApproved() {
        UUID documentId = UUID.randomUUID();
        when(reviews.edit(eq(AGENT_ID), eq(documentId), eq("New body."))).thenReturn(document(DocumentStatus.READY_FOR_REVIEW));

        assertThat(mvc.patch().uri("/api/v1/documents/" + documentId)
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"New body.\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isNotEqualTo("APPROVED");
    }

    @Test
    void editIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        when(reviews.edit(any(), any(), any())).thenThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID()));

        assertThat(mvc.patch().uri("/api/v1/documents/" + documentId)
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"New body.\"}"))
                .hasStatus(403);
    }

    @Test
    void editRejectsABlankBody() {
        UUID documentId = UUID.randomUUID();

        assertThat(mvc.patch().uri("/api/v1/documents/" + documentId)
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"\"}"))
                .hasStatus(400);
    }

    // --- POST /documents/{documentId}/regenerate ---

    @Test
    void regenerateSucceedsAndNeverReturnsApproved() {
        UUID documentId = UUID.randomUUID();
        when(reviews.regenerate(AGENT_ID, documentId)).thenReturn(document(DocumentStatus.READY_FOR_REVIEW));

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/regenerate").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isNotEqualTo("APPROVED");
    }

    @Test
    void regenerateIsConflictWhenIllegalFromCurrentStatus() {
        UUID documentId = UUID.randomUUID();
        when(reviews.regenerate(AGENT_ID, documentId))
                .thenThrow(new IllegalDocumentTransitionException(DocumentStatus.APPROVED, "regenerate"));

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/regenerate").with(user(AGENT_ID.toString())))
                .hasStatus(409);
    }

    // --- POST /documents/{documentId}/approve ---

    @Test
    void approveSucceedsAndIsTheOnlyRouteToApproved() {
        UUID documentId = UUID.randomUUID();
        when(reviews.approve(AGENT_ID, documentId)).thenReturn(document(DocumentStatus.APPROVED));

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/approve").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("APPROVED");
    }

    @Test
    void approveIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        when(reviews.approve(any(), any())).thenThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID()));

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/approve").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- GET /documents/{documentId}/sources ---

    @Test
    void sourcesSucceedsWhenAuthorized() {
        UUID documentId = UUID.randomUUID();
        when(reviews.sources(AGENT_ID, documentId)).thenReturn(List.of());

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId + "/sources").with(user(AGENT_ID.toString())))
                .hasStatusOk();
    }

    @Test
    void sourcesIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        when(reviews.sources(AGENT_ID, documentId)).thenThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID()));

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId + "/sources").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- GET /documents/{documentId}/export.pdf ---

    @Test
    void exportPdfSucceedsWhenAuthorized() {
        UUID documentId = UUID.randomUUID();
        when(reviews.exportToPdf(AGENT_ID, documentId)).thenReturn(new byte[] {1, 2, 3});

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId + "/export.pdf").with(user(AGENT_ID.toString())))
                .hasStatusOk();
    }

    @Test
    void exportPdfIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        when(reviews.exportToPdf(AGENT_ID, documentId)).thenThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID()));

        assertThat(mvc.get().uri("/api/v1/documents/" + documentId + "/export.pdf").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- POST /documents/{documentId}/export/google-docs ---

    @Test
    void exportToGoogleDocsReturnsTheDocLinkWhenAuthorized() {
        UUID documentId = UUID.randomUUID();
        when(reviews.exportToGoogleDocs(AGENT_ID, documentId))
                .thenReturn(new GoogleDocsExport("https://docs.google.com/document/d/abc/edit"));

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/export/google-docs").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.url").isEqualTo("https://docs.google.com/document/d/abc/edit");
    }

    @Test
    void exportToGoogleDocsIsNotImplementedWhenTheConnectorIsOff() {
        UUID documentId = UUID.randomUUID();
        doThrow(new GoogleDocsExportNotConfiguredException()).when(reviews).exportToGoogleDocs(AGENT_ID, documentId);

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/export/google-docs").with(user(AGENT_ID.toString())))
                .hasStatus(501);
    }

    @Test
    void exportToGoogleDocsIsBadGatewayWhenGoogleFails() {
        UUID documentId = UUID.randomUUID();
        doThrow(new GoogleDocsExportFailedException(documentId, new IllegalStateException("upstream down")))
                .when(reviews).exportToGoogleDocs(AGENT_ID, documentId);

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/export/google-docs").with(user(AGENT_ID.toString())))
                .hasStatus(502);
    }

    @Test
    void exportToGoogleDocsIsForbiddenWhenDenied() {
        UUID documentId = UUID.randomUUID();
        doThrow(new AccessDeniedException(AGENT_ID, UUID.randomUUID())).when(reviews).exportToGoogleDocs(AGENT_ID, documentId);

        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/export/google-docs").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }
}
