package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseNotFoundException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.IllegalCaseTransitionException;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraft;
import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraftService;
import com.scrooge.crm.clientrequest.domain.mailbox.CaseMailService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(CaseController.class)
@Import({LocalSecurityConfig.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ActiveProfiles("local")
class CaseControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard staffReadGuard;

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final String VALID_CREATE = """
        {"category":"PERSONAL_DETAILS_CHANGE","clientName":"Tan Wei Ming","clientRef":"CLI-1001","details":"Moved house"}""";

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    CaseService service;

    @MockitoBean
    CaseMailService mail;

    @MockitoBean
    CaseContextService contexts;

    @MockitoBean
    ReplyDraftService drafts;

    @MockitoBean
    com.scrooge.crm.clientrequest.domain.documents.DocumentCheckService documentChecks;

    @MockitoBean
    com.scrooge.crm.clientrequest.domain.context.ClientProfileUpdateService profileUpdates;

    @Test
    void createReturns401WithoutAnAgent() {
        assertThat(mvc.post().uri("/api/v1/cases").contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE))
            .hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(service);
    }

    @Test
    void createRejectsAnAgentIdWithUnsafeCharacters() {
        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "a b;c")
            .contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE))
            .hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(service);
    }

    @Test
    void createReturns201WithLocationAndUsesTheCallerAsAgent() {
        when(service.create(any(), eq("agent-1"))).thenReturn(detail(CaseStatus.NEW));

        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE))
            .hasStatus(HttpStatus.CREATED)
            .hasHeader("Location", "/api/v1/cases/CASE-2026-1001")
            .bodyJson().extractingPath("$.requestCase.status").isEqualTo("NEW");
    }

    @Test
    void aCaseOpenedFromAProposalSaysWhatItWasProposedFrom() {
        when(service.create(any(), eq("agent-1"))).thenReturn(detail(CaseStatus.NEW));

        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"category":"TRANSACTION_DISPUTE","clientName":"Amelia Tan","clientRef":"CLI-1","details":"Charged twice",
                 "proposedFrom":"TRANSCRIPT"}""")).hasStatus(HttpStatus.CREATED);
        verify(service).create(eq(new CreateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, "Amelia Tan", "CLI-1", "Charged twice",
            com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService.Source.TRANSCRIPT)), eq("agent-1"));
    }

    @Test
    void createReturns400ForABlankClientName() {
        String body = """
            {"category":"PERSONAL_DETAILS_CHANGE","clientName":" ","clientRef":"CLI-1001","details":"x"}""";

        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson().extractingPath("$.errors[0].field").isEqualTo("clientName");
        verifyNoInteractions(service);
    }

    @Test
    void createReturns400ForAnUnknownCategory() {
        String body = """
            {"category":"NOPE","clientName":"A","clientRef":"B","details":"x"}""";

        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listReturnsAPagedEnvelopeNeverABareArray() {
        CaseView view = detail(CaseStatus.NEW).view();
        when(service.list(eq("agent-1"), any(), any(), anyBoolean(), any(), anyBoolean(), anyBoolean(), anyInt(), anyInt()))
            .thenReturn(new PageImpl<>(List.of(view), PageRequest.of(0, 20), 1));

        assertThat(mvc.get().uri("/api/v1/cases").header("X-Agent-Id", "agent-1"))
            .hasStatusOk()
            .bodyJson().extractingPath("$.page.totalElements").isEqualTo(1);
    }

    @Test
    void listPassesThePriorityFilterAndSortAndShowsWhyACaseHasItsPriority() {
        RequestCase requestCase = detail(CaseStatus.NEW).view().requestCase();
        CaseView view = new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false,
            new com.scrooge.crm.clientrequest.domain.priority.PriorityMatch(1, "Card lost or stolen", List.of("the email mentions \"stolen\"")));
        when(service.list("agent-1", null, null, false, 1, true, false, 0, 20)).thenReturn(new PageImpl<>(List.of(view), PageRequest.of(0, 20), 1));

        assertThat(mvc.get().uri("/api/v1/cases?priority=1&sort=priority").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.items[0].priority.rank", v -> v.assertThat().isEqualTo(1))
            .hasPathSatisfying("$.items[0].priority.rule", v -> v.assertThat().isEqualTo("Card lost or stolen"))
            .hasPathSatisfying("$.items[0].priority.because[0]", v -> v.assertThat().isEqualTo("the email mentions \"stolen\""));
        assertThat(mvc.get().uri("/api/v1/cases?sort=oldest").header("X-Agent-Id", "agent-1")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void casesByClientCarryOnlyWhatFollowUpsNeed() {
        RequestCase requestCase = detail(CaseStatus.NEW).view().requestCase();
        CaseView open = new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false, null,
            com.scrooge.crm.clientrequest.domain.CaseDeadlines.State.OVERDUE);
        CaseService.ClientCases.Completed fixed = new CaseService.ClientCases.Completed(requestCase, java.time.Instant.now(), true);
        when(service.clientCases("agent-1")).thenReturn(new CaseService.ClientCases(List.of(open), List.of(fixed)));

        assertThat(mvc.get().uri("/api/v1/cases/by-client").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.open[0].deadline", v -> v.assertThat().isEqualTo("OVERDUE"))
            .hasPathSatisfying("$.open[0].clientRef", v -> v.assertThat().isEqualTo(requestCase.clientRef()))
            .doesNotHavePath("$.open[0].details")
            .hasPathSatisfying("$.completed[0].handedOver", v -> v.assertThat().isEqualTo(true))
            .doesNotHavePath("$.completed[0].details");
    }

    @Test
    void listCapsThePageSizeAt100() {
        assertThat(mvc.get().uri("/api/v1/cases?size=101").header("X-Agent-Id", "agent-1"))
            .hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(service);
    }

    @Test
    void getReturns404ForACaseTheAgentDoesNotOwn() {
        when(service.get("CASE-2026-9999", "agent-2")).thenThrow(new CaseNotFoundException("CASE-2026-9999"));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-9999").header("X-Agent-Id", "agent-2"))
            .hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void changeStatusReturns409ForAnIllegalTransition() {
        when(service.changeStatus("CASE-2026-1001", "agent-1", CaseStatus.COMPLETED, null))
            .thenThrow(new IllegalCaseTransitionException(CaseStatus.NEW, CaseStatus.COMPLETED));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/status").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"targetStatus\":\"COMPLETED\"}"))
            .hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void changeStatusReturnsTheUpdatedCase() {
        when(service.changeStatus("CASE-2026-1001", "agent-1", CaseStatus.ESCALATED, "Needs senior review"))
            .thenReturn(detail(CaseStatus.ESCALATED));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/status").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetStatus\":\"ESCALATED\",\"reason\":\"Needs senior review\"}"))
            .hasStatusOk()
            .bodyJson().extractingPath("$.requestCase.status").isEqualTo("ESCALATED");
    }

    @Test
    void completingWithConfirmedProfileChangesGoesThroughTheProfileUpdate() {
        when(profileUpdates.complete(eq("CASE-2026-1001"), eq("agent-1"), any(com.scrooge.crm.clientrequest.domain.context.ProfileChanges.class)))
            .thenReturn(detail(CaseStatus.COMPLETED));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/status").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetStatus\":\"COMPLETED\",\"profileChanges\":{\"address\":\"10 Marina Boulevard\",\"postalCode\":\"018983\"}}"))
            .hasStatusOk()
            .bodyJson().extractingPath("$.requestCase.status").isEqualTo("COMPLETED");
        verifyNoInteractions(service);
    }

    @Test
    void aFailedProfileUpdateIsReportedAndTheCaseStaysApproved() {
        when(profileUpdates.complete(eq("CASE-2026-1001"), eq("agent-1"), any(com.scrooge.crm.clientrequest.domain.context.ProfileChanges.class)))
            .thenThrow(new com.scrooge.crm.clientrequest.domain.context.ProfileUpdateException(
                com.scrooge.crm.clientrequest.domain.context.ProfileUpdateException.Reason.UNAVAILABLE, "down", null));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/status").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetStatus\":\"COMPLETED\",\"profileChanges\":{\"address\":\"10 Marina Boulevard\"}}"))
            .hasStatus(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void completingWithoutProfileChangesStillJustCompletes() {
        when(service.changeStatus("CASE-2026-1001", "agent-1", CaseStatus.COMPLETED, null)).thenReturn(detail(CaseStatus.COMPLETED));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/status").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetStatus\":\"COMPLETED\",\"profileChanges\":{\"address\":\" \"}}"))
            .hasStatusOk();
        verifyNoInteractions(profileUpdates);
    }

    @Test
    void flagAndUnflagActOnTheCallersOwnFlag() {
        when(service.flag("CASE-2026-1001", "agent-1")).thenReturn(detail(CaseStatus.NEW));
        when(service.unflag("CASE-2026-1001", "agent-1")).thenReturn(detail(CaseStatus.NEW));

        assertThat(mvc.put().uri("/api/v1/cases/CASE-2026-1001/flag").header("X-Agent-Id", "agent-1")).hasStatusOk();
        assertThat(mvc.delete().uri("/api/v1/cases/CASE-2026-1001/flag").header("X-Agent-Id", "agent-1")).hasStatusOk();
        verify(service).flag("CASE-2026-1001", "agent-1");
        verify(service).unflag("CASE-2026-1001", "agent-1");
    }

    @Test
    void aRepeatIsMergedOrDismissedByCaseNumberAndTheSuggestionSaysWhy() {
        RequestCase original = detail(CaseStatus.NEW).view().requestCase();
        CaseDetail repeat = detail(CaseStatus.NEW);
        CaseDetail suggested = new CaseDetail(repeat.view(), List.of(), List.of(), List.of(), List.of(), List.of(),
            new com.scrooge.crm.clientrequest.domain.RepeatCases.Suggestion(original, List.of("Both mention 88412093")), null);
        when(service.get("CASE-2026-1002", "agent-1")).thenReturn(suggested);
        when(service.merge("CASE-2026-1002", "agent-1", "CASE-2026-1001")).thenReturn(detail(CaseStatus.NEW));
        when(service.notARepeat("CASE-2026-1002", "agent-1", "CASE-2026-1001")).thenReturn(repeat);

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1002").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.repeatOf.caseNumber", v -> v.assertThat().isEqualTo("CASE-2026-1001"))
            .hasPathSatisfying("$.repeatOf.reasons[0]", v -> v.assertThat().isEqualTo("Both mention 88412093"))
            .hasPathSatisfying("$.mergedInto", v -> v.assertThat().isNull());
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1002/merge").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"caseNumber\":\" CASE-2026-1001 \"}")).hasStatusOk();
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1002/not-a-repeat").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"caseNumber\":\"CASE-2026-1001\"}")).hasStatusOk();
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1002/merge").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"caseNumber\":\"\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        verify(service).merge("CASE-2026-1002", "agent-1", "CASE-2026-1001");
        verify(service).notARepeat("CASE-2026-1002", "agent-1", "CASE-2026-1001");
    }

    @Test
    void similarCasesSayHowTheyEndedInFixedFieldsOnly() {
        RequestCase done = detail(CaseStatus.COMPLETED).view().requestCase();
        var closest = new com.scrooge.crm.clientrequest.domain.SimilarCases.Similar(done, NOW.plus(java.time.Duration.ofHours(30)),
            List.of(), List.of("Both mention 88412093"));
        when(service.similar("CASE-2026-1002", "agent-1")).thenReturn(new com.scrooge.crm.clientrequest.domain.SimilarCases(
            1, 0, java.time.Duration.ofHours(30), List.of(), List.of(closest)));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1002/similar").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.typicalHours", v -> v.assertThat().isEqualTo(30))
            .hasPathSatisfying("$.closest[0].caseNumber", v -> v.assertThat().isEqualTo("CASE-2026-1001"))
            .hasPathSatisfying("$.closest[0].outcome", v -> v.assertThat().isEqualTo("COMPLETED"))
            .hasPathSatisfying("$.closest[0].hoursTaken", v -> v.assertThat().isEqualTo(30))
            .doesNotHavePath("$.closest[0].details")
            .doesNotHavePath("$.closest[0].clientName");
    }

    @Test
    void createRejectsTheRetiredAccountApplicationCategory() {
        String body = """
            {"category":"ACCOUNT_APPLICATION","clientName":"A","clientRef":"B","details":"x"}""";

        assertThat(mvc.post().uri("/api/v1/cases").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(service);
    }

    @Test
    void updateRequirementPassesTheCodeStatusAndNote() {
        when(service.updateRequirement("CASE-2026-1001", "agent-1", RequirementCode.IDENTITY_DOCUMENT, RequirementStatus.RECEIVED, null, "NRIC front and back"))
            .thenReturn(detail(CaseStatus.IN_REVIEW));

        assertThat(mvc.put().uri("/api/v1/cases/CASE-2026-1001/requirements/IDENTITY_DOCUMENT").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"RECEIVED\",\"note\":\"NRIC front and back\"}"))
            .hasStatusOk();
    }

    @Test
    void replyReturns409WhenGmailIsNotConnected() {
        when(mail.reply("CASE-2026-1001", "agent-1", "Please send your NRIC")).thenThrow(new MailboxException.NotConnected());

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/replies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Please send your NRIC\"}"))
            .hasStatus(HttpStatus.CONFLICT)
            .bodyJson().extractingPath("$.title").isEqualTo("Gmail is not connected");
    }

    @Test
    void replyRejectsAnEmptyBody() {
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/replies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"  \"}"))
            .hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mail);
    }

    @Test
    void attachmentsDownloadAsAttachmentsNeverInline() {
        java.util.UUID id = java.util.UUID.randomUUID();
        when(mail.attachment("CASE-2026-1001", "agent-1", id))
            .thenReturn(new CaseMailService.AttachmentContent("bill.pdf", "application/pdf", new byte[] {1, 2, 3}));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1001/attachments/" + id).header("X-Agent-Id", "agent-1"))
            .hasStatusOk()
            .hasHeader("X-Content-Type-Options", "nosniff")
            .headers().satisfies(h -> assertThat(h.getFirst("Content-Disposition")).startsWith("attachment;"));
    }

    @Test
    void aCaseEnteredByHandSaysItCannotBeAnsweredByEmail() {
        when(service.get("CASE-2026-1001", "agent-1")).thenReturn(detail(CaseStatus.NEW));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1001").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.requestCase.source", v -> v.assertThat().isEqualTo("MANUAL"))
            .hasPathSatisfying("$.requestCase.replyByEmail", v -> v.assertThat().isEqualTo(false));
    }

    @Test
    void clientContextExplainsWhyRecordsAreMissing() {
        when(contexts.contextFor("CASE-2026-1001", "agent-1")).thenReturn(new CaseContext(CaseContext.Status.NOT_LINKED,
            "Not a Client Management client", null, List.of(), List.of(), List.of()));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1001/client-context").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.status", v -> v.assertThat().isEqualTo("NOT_LINKED"))
            .hasPathSatisfying("$.accounts", v -> v.assertThat().asList().isEmpty());
    }

    @Test
    void replyDraftReturnsTheSuggestionWithoutSendingAnything() {
        when(drafts.draft("CASE-2026-1001", "agent-1")).thenReturn(new ReplyDraft("Dear Wei Ming,", "template", null,
            List.of("Still needed: Identity document"), List.of("Replace [Your name] with your name.")));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-2026-1001/reply-draft").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.text", v -> v.assertThat().isEqualTo("Dear Wei Ming,"))
            .hasPathSatisfying("$.generatedBy", v -> v.assertThat().isEqualTo("template"));
        verifyNoInteractions(mail);
    }

    @Test
    void documentChecksListEachAttachmentWithItsChecksAndEvidence() {
        var attachment = new com.scrooge.crm.clientrequest.domain.CaseAttachment(java.util.UUID.randomUUID(), "gm-1",
            new com.scrooge.crm.clientrequest.domain.MailMessage.Attachment("att-1", "bill.pdf", "application/pdf", 1000), NOW);
        var extraction = new com.scrooge.crm.clientrequest.domain.documents.Extraction(
            com.scrooge.crm.clientrequest.domain.documents.DocumentKind.UTILITY_BILL, List.of("TAN WEI MING"), "Blk 412 #05-118 Singapore 460412",
            java.time.LocalDate.of(2026, 10, 2), null, "Lion City Utilities", null, null, List.of(), null, null, null,
            List.of(com.scrooge.crm.clientrequest.domain.documents.ReadingWarning.INSTRUCTIONS));
        var check = new com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Check("recent", "Dated within the last 3 months",
            com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome.PASS, "Dated 2 Oct 2026");
        when(documentChecks.forCase("CASE-2026-1001", "agent-1")).thenReturn(List.of(new com.scrooge.crm.clientrequest.domain.documents.DocumentCheckService.DocumentResult(
            attachment, null, extraction, RequirementCode.PROOF_OF_NEW_DETAILS, List.of(check))));

        assertThat(mvc.get().uri("/api/v1/cases/CASE-2026-1001/document-checks").header("X-Agent-Id", "agent-1"))
            .hasStatusOk().bodyJson()
            .hasPathSatisfying("$.documents[0].kindLabel", v -> v.assertThat().isEqualTo("a utility bill"))
            .hasPathSatisfying("$.documents[0].requirement", v -> v.assertThat().isEqualTo("PROOF_OF_NEW_DETAILS"))
            .hasPathSatisfying("$.documents[0].read.issueDate", v -> v.assertThat().isEqualTo("2026-10-02"))
            .hasPathSatisfying("$.documents[0].checks[0].outcome", v -> v.assertThat().isEqualTo("PASS"))
            .hasPathSatisfying("$.documents[0].checks[0].evidence", v -> v.assertThat().isEqualTo("Dated 2 Oct 2026"))
            .hasPathSatisfying("$.documents[0].warnings[0].code", v -> v.assertThat().isEqualTo("INSTRUCTIONS"))
            .hasPathSatisfying("$.documents[0].warnings[0].label", v -> v.assertThat().asString().startsWith("Text on this document"));
    }

    private static CaseDetail detail(CaseStatus status) {
        RequestCase requestCase = RequestCase.open(
            "CASE-2026-1001", RequestCategory.PERSONAL_DETAILS_CHANGE, "Tan Wei Ming", "CLI-1001", "Moved house", java.util.UUID.randomUUID(), NOW);
        if (status != CaseStatus.NEW) {
            requestCase.moveTo(status, NOW);
        }
        return new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}