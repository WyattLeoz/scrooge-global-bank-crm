package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.CaseContextResponse;
import com.scrooge.crm.clientrequest.api.dto.DocumentChecksResponse;
import com.scrooge.crm.clientrequest.domain.documents.DocumentCheckService;
import com.scrooge.crm.clientrequest.api.dto.CaseDetailResponse;
import com.scrooge.crm.clientrequest.api.dto.CasePageResponse;
import com.scrooge.crm.clientrequest.api.dto.ChangeStatusRequest;
import com.scrooge.crm.clientrequest.api.dto.ClientCasesResponse;
import com.scrooge.crm.clientrequest.api.dto.CreateCaseRequest;
import com.scrooge.crm.clientrequest.api.dto.RepeatCaseRequest;
import com.scrooge.crm.clientrequest.api.dto.ReplyDraftResponse;
import com.scrooge.crm.clientrequest.api.dto.ReplyRequest;
import com.scrooge.crm.clientrequest.api.dto.SimilarCasesResponse;
import com.scrooge.crm.clientrequest.api.dto.UpdateCaseRequest;
import com.scrooge.crm.clientrequest.api.dto.UpdateRequirementRequest;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.UpdateCaseCommand;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import com.scrooge.crm.clientrequest.domain.context.ClientProfileUpdateService;
import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraftService;
import com.scrooge.crm.clientrequest.domain.mailbox.CaseMailService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/cases")
@Validated
public class CaseController {

    private final CaseService service;
    private final CaseMailService mail;
    private final CaseContextService contexts;
    private final ReplyDraftService drafts;
    private final DocumentCheckService documentChecks;
    private final ClientProfileUpdateService profileUpdates;

    public CaseController(CaseService service, CaseMailService mail, CaseContextService contexts, ReplyDraftService drafts,
                          DocumentCheckService documentChecks, ClientProfileUpdateService profileUpdates) {
        this.service = service;
        this.mail = mail;
        this.contexts = contexts;
        this.drafts = drafts;
        this.documentChecks = documentChecks;
        this.profileUpdates = profileUpdates;
    }

    @PostMapping
    ResponseEntity<CaseDetailResponse> create(@Valid @RequestBody CreateCaseRequest request, Authentication caller) {
        CaseDetailResponse created = CaseDetailResponse.from(service.create(
            new CreateCaseCommand(request.category(), request.clientName().trim(), request.clientRef().trim(), request.details().trim(),
                request.proposedFrom()),
            caller.getName()));
        return ResponseEntity.created(URI.create("/api/v1/cases/" + created.requestCase().caseNumber())).body(created);
    }

    @GetMapping
    CasePageResponse list(
        @RequestParam(required = false) CaseStatus status,
        @RequestParam(required = false) RequestCategory category,
        @RequestParam(defaultValue = "false") boolean flagged,
        @RequestParam(defaultValue = "false") boolean dueSoon,
        @RequestParam(required = false) @Min(0) @Max(20) Integer priority,
        @RequestParam(defaultValue = "newest") @jakarta.validation.constraints.Pattern(regexp = "newest|priority") String sort,
        @RequestParam(defaultValue = "0") @Min(0) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
        Authentication caller
    ) {
        return CasePageResponse.from(service.list(caller.getName(), status, category, flagged, priority, "priority".equals(sort), dueSoon, page,
            size));
    }

    /** My open cases and those completed in the last 30 days, by client, for Follow-ups. */
    @GetMapping("/by-client")
    ClientCasesResponse byClient(Authentication caller) {
        return ClientCasesResponse.from(service.clientCases(caller.getName()));
    }

    @GetMapping("/{caseNumber}")
    CaseDetailResponse get(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.get(caseNumber, caller.getName()));
    }

    @PatchMapping("/{caseNumber}")
    CaseDetailResponse edit(@PathVariable String caseNumber, @Valid @RequestBody UpdateCaseRequest request, Authentication caller) {
        return CaseDetailResponse.from(service.edit(
            caseNumber,
            caller.getName(),
            new UpdateCaseCommand(request.category(), trimmed(request.clientName()), trimmed(request.clientRef()), trimmed(request.details()),
                request.dueAt())));
    }

    @PostMapping("/{caseNumber}/status")
    CaseDetailResponse changeStatus(@PathVariable String caseNumber, @Valid @RequestBody ChangeStatusRequest request, Authentication caller) {
        if (request.targetStatus() == CaseStatus.COMPLETED && request.profileChanges() != null && !request.profileChanges().toChanges().isEmpty()) {
            return CaseDetailResponse.from(profileUpdates.complete(caseNumber, caller.getName(), request.profileChanges().toChanges()));
        }
        return CaseDetailResponse.from(service.changeStatus(caseNumber, caller.getName(), request.targetStatus(), request.reason()));
    }

    @PostMapping("/{caseNumber}/category/confirm")
    CaseDetailResponse confirmCategory(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.confirmCategory(caseNumber, caller.getName()));
    }

    @PutMapping("/{caseNumber}/requirements/{code}")
    CaseDetailResponse updateRequirement(
        @PathVariable String caseNumber,
        @PathVariable RequirementCode code,
        @Valid @RequestBody UpdateRequirementRequest request,
        Authentication caller
    ) {
        return CaseDetailResponse.from(service.updateRequirement(
            caseNumber, caller.getName(), code, request.status(), request.attachmentId(), request.note()));
    }

    @PostMapping("/{caseNumber}/replies")
    CaseDetailResponse reply(@PathVariable String caseNumber, @Valid @RequestBody ReplyRequest request, Authentication caller) {
        return CaseDetailResponse.from(mail.reply(caseNumber, caller.getName(), request.body()));
    }

    /** The client's profile, accounts, recent transactions with rule-based findings, and other cases. */
    @GetMapping("/{caseNumber}/client-context")
    CaseContextResponse clientContext(@PathVariable String caseNumber, Authentication caller) {
        return CaseContextResponse.from(contexts.contextFor(caseNumber, caller.getName()));
    }

    /** A suggested reply for the agent to edit and send; nothing is sent or stored. */
    @PostMapping("/{caseNumber}/reply-draft")
    ReplyDraftResponse replyDraft(@PathVariable String caseNumber, Authentication caller) {
        return ReplyDraftResponse.from(drafts.draft(caseNumber, caller.getName()));
    }

    /** Each attachment's reading and, for the checklist item it is evidence for, the checks with their evidence. */
    @GetMapping("/{caseNumber}/document-checks")
    DocumentChecksResponse documentChecks(@PathVariable String caseNumber, Authentication caller) {
        return DocumentChecksResponse.from(documentChecks.forCase(caseNumber, caller.getName()));
    }

    @PostMapping("/{caseNumber}/attachments/{attachmentId}/reading")
    CaseDetailResponse readAttachment(@PathVariable String caseNumber, @PathVariable UUID attachmentId, Authentication caller) {
        return CaseDetailResponse.from(mail.readAttachment(caseNumber, caller.getName(), attachmentId));
    }

    /** Streams an attachment from the agent's Gmail. Always a download, never rendered inline. */
    @GetMapping("/{caseNumber}/attachments/{attachmentId}")
    ResponseEntity<byte[]> attachment(@PathVariable String caseNumber, @PathVariable UUID attachmentId, Authentication caller) {
        CaseMailService.AttachmentContent content = mail.attachment(caseNumber, caller.getName(), attachmentId);
        MediaType type;
        try {
            type = MediaType.parseMediaType(content.mimeType());
        } catch (RuntimeException e) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
            .contentType(type)
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(content.filename(), StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
            .body(content.bytes());
    }

    /** How my closed cases in this case's category ended, and the closest few. */
    @GetMapping("/{caseNumber}/similar")
    SimilarCasesResponse similar(@PathVariable String caseNumber, Authentication caller) {
        return SimilarCasesResponse.from(service.similar(caseNumber, caller.getName()));
    }

    /** Merges this case into the earlier one it repeats. Answers with the case that carries on. */
    @PostMapping("/{caseNumber}/merge")
    CaseDetailResponse merge(@PathVariable String caseNumber, @Valid @RequestBody RepeatCaseRequest request, Authentication caller) {
        return CaseDetailResponse.from(service.merge(caseNumber, caller.getName(), request.caseNumber().trim()));
    }

    @PostMapping("/{caseNumber}/not-a-repeat")
    CaseDetailResponse notARepeat(@PathVariable String caseNumber, @Valid @RequestBody RepeatCaseRequest request, Authentication caller) {
        return CaseDetailResponse.from(service.notARepeat(caseNumber, caller.getName(), request.caseNumber().trim()));
    }

    @PutMapping("/{caseNumber}/flag")
    CaseDetailResponse flag(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.flag(caseNumber, caller.getName()));
    }

    @DeleteMapping("/{caseNumber}/flag")
    CaseDetailResponse unflag(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.unflag(caseNumber, caller.getName()));
    }

    private static String trimmed(String value) {
        return value == null ? null : value.trim();
    }
}