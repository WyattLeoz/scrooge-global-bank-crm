package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.EditDocumentRequest;
import com.scrooge.crm.meetingcopilot.api.dto.GeneratedDocumentResponse;
import com.scrooge.crm.meetingcopilot.api.dto.GoogleDocsExportResponse;
import com.scrooge.crm.meetingcopilot.api.dto.SourceReferencePage;
import com.scrooge.crm.meetingcopilot.domain.review.DocumentReviewService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * One generated document: read it, edit it, regenerate it, approve it, see
 * its sources. Every method delegates to {@link DocumentReviewService},
 * which authorizes agent-to-client access before touching anything -
 * invariant 1 - so this controller holds no repository or access-control
 * dependency of its own.
 */
@RestController
@RequestMapping(path = "/api/v1/documents/{documentId}", produces = MediaType.APPLICATION_JSON_VALUE)
public class GeneratedDocumentController {

    private final DocumentReviewService reviews;

    public GeneratedDocumentController(DocumentReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping
    public GeneratedDocumentResponse get(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return GeneratedDocumentResponse.from(reviews.get(agentId, documentId));
    }

    @PatchMapping
    public GeneratedDocumentResponse edit(
            Authentication authentication, @PathVariable UUID documentId, @Valid @RequestBody EditDocumentRequest request) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return GeneratedDocumentResponse.from(reviews.edit(agentId, documentId, request.body()));
    }

    @PostMapping("/regenerate")
    public GeneratedDocumentResponse regenerate(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return GeneratedDocumentResponse.from(reviews.regenerate(agentId, documentId));
    }

    @PostMapping("/approve")
    public GeneratedDocumentResponse approve(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return GeneratedDocumentResponse.from(reviews.approve(agentId, documentId));
    }

    @GetMapping("/sources")
    public SourceReferencePage sources(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return SourceReferencePage.from(reviews.sources(agentId, documentId));
    }

    /** A real, working PDF export (spec point 9) - never a fake success. */
    @GetMapping(path = "/export.pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> exportPdf(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        byte[] pdf = reviews.exportToPdf(agentId, documentId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"meeting-brief.pdf\"")
                .body(pdf);
    }

    /**
     * Copies the document into a Google Doc and returns its link. 501 when the
     * Google Docs connector is switched off, 502 when Google fails the upload
     * (spec point 8) - never a fake success.
     */
    @PostMapping("/export/google-docs")
    public GoogleDocsExportResponse exportToGoogleDocs(Authentication authentication, @PathVariable UUID documentId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return GoogleDocsExportResponse.from(reviews.exportToGoogleDocs(agentId, documentId));
    }
}
