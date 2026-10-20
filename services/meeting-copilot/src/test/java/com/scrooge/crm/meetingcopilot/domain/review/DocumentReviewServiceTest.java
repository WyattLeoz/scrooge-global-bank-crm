package com.scrooge.crm.meetingcopilot.domain.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatCompletionPort;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.conversation.CitationPolicy;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocumentRepository;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefExportPort;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Agent-facing review actions on a document. The model is a named fake - a lambda {@link ChatCompletionPort} that
 * says exactly what a model might say - so this proves what the service does with a reply (strip tags, keep the
 * source chat, trace the same sources), not how a real model behaves. Every repository and the export ports are
 * Mockito mocks.
 */
class DocumentReviewServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID CLIENT = UUID.randomUUID();

    private final AgentClientAccessService accessControl = mock(AgentClientAccessService.class);
    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final SourceReferenceRepository sourceReferences = mock(SourceReferenceRepository.class);
    private final ContextItemRepository contextItems = mock(ContextItemRepository.class);
    private final MeetingBriefExportPort exportPort = mock(MeetingBriefExportPort.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private final Meeting meeting = Meeting.schedule(UUID.randomUUID(), OWNER, CLIENT, "Quarterly review",
            NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    private final UUID sourceChat = UUID.randomUUID();

    private final ContextItem crmNote = ContextItem.select(UUID.randomUUID(), UUID.randomUUID(), SourceKind.CRM_NOTE,
            "note-1", NOW, "Renewed mortgage last quarter", "CRM note", null, "hash-1", 0);
    private final ContextItem email = ContextItem.select(UUID.randomUUID(), UUID.randomUUID(), SourceKind.GMAIL_THREAD,
            "msg-9", NOW, "Asked about fees", "Re: fees", null, "hash-2", 1);

    private DocumentReviewService service(ChatCompletionPort generator) {
        when(accessControl.authorize(OWNER, CLIENT)).thenReturn(new ClientAccessGrant(OWNER, CLIENT));
        return new DocumentReviewService(Clock.fixed(NOW, ZoneOffset.UTC), accessControl, meetings, documents, sourceReferences,
                contextItems, generator, exportPort, events);
    }

    /** A saved document from {@link #sourceChat} that cites {@link #crmNote} and {@link #email}. */
    private GeneratedDocument savedDocument() {
        GeneratedDocument document = GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "Original body", sourceChat, NOW);
        when(documents.findById(document.id())).thenReturn(Optional.of(document));
        when(meetings.findById(meeting.id())).thenReturn(Optional.of(meeting));
        when(sourceReferences.findByDocumentId(document.id())).thenReturn(List.of(reference(document, crmNote), reference(document, email)));
        when(contextItems.findById(crmNote.id())).thenReturn(Optional.of(crmNote));
        when(contextItems.findById(email.id())).thenReturn(Optional.of(email));
        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return document;
    }

    private static SourceReference reference(GeneratedDocument document, ContextItem item) {
        return SourceReference.trace(UUID.randomUUID(), document.id(), item.id(), item.sourceKind(), item.sourceRef(),
                item.occurredAt(), item.title(), item.sourceUrl(), NOW);
    }

    @Test
    void administratorCanReadSavedDocumentsAndSourcesOnlyForAnAccessibleClient() {
        var scope = mock(com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope.class);
        when(scope.isAdministrator()).thenReturn(true);
        when(scope.canReadClient(CLIENT.toString())).thenReturn(true);
        var service = service(mock(ChatCompletionPort.class));
        service.configureStaffReads(scope);
        var document = savedDocument();
        UUID admin = UUID.randomUUID();
        assertThat(service.get(admin, document.id())).isSameAs(document);
        assertThat(service.sources(admin, document.id())).hasSize(2);
        when(scope.canReadClient(CLIENT.toString())).thenReturn(false);
        assertThatThrownBy(() -> service.get(admin, document.id())).isInstanceOf(AccessDeniedException.class);
    }

    // --- E.1: regenerate runs the same citation policy as a chat reply ----------------------------------

    @Test
    void regenerateStripsEveryTagTheModelCopiesSoNoneReachesTheBodyOrThePdf() {
        GeneratedDocument original = savedDocument();
        DocumentReviewService service = service(request -> new ChatTurnResult.FinalReply(
                "## Overview\n- Renewed mortgage [CRM_NOTE note-1]\n- Asked about fees [GMAIL_THREAD msg-9]\n- Made-up claim [CRM_NOTE made-up]"));

        GeneratedDocument regenerated = service.regenerate(OWNER, original.id());

        assertThat(regenerated.version()).isEqualTo(2);
        assertThat(regenerated.body()).isEqualTo("## Overview\n- Renewed mortgage\n- Asked about fees\n- Made-up claim");
        // And the PDF path: what the PDF engine is handed is built from that body, so it carries no tag either.
        when(documents.findById(regenerated.id())).thenReturn(Optional.of(regenerated));
        service.exportToPdf(OWNER, regenerated.id());
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(exportPort).exportToPdf(any(), html.capture());
        assertThat(html.getValue()).doesNotContain("[CRM_NOTE").doesNotContain("[GMAIL_THREAD").contains("Renewed mortgage");
    }

    @Test
    void aReplyWithoutTagsPassesThroughUntouched() {
        GeneratedDocument original = savedDocument();

        GeneratedDocument regenerated = service(request -> new ChatTurnResult.FinalReply("## Overview\n- Plain bullet."))
                .regenerate(OWNER, original.id());

        assertThat(regenerated.body()).isEqualTo("## Overview\n- Plain bullet.");
    }

    @Test
    void theModelIsShownEachItemWithTheOneTagFormatAndToldNotToWriteTheTagsBack() {
        GeneratedDocument original = savedDocument();
        List<ChatRequest> seen = new ArrayList<>();

        service(request -> {
            seen.add(request);
            return new ChatTurnResult.FinalReply("ok");
        }).regenerate(OWNER, original.id());

        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).systemContext())
                .contains("- " + CitationPolicy.tag(crmNote) + " Renewed mortgage last quarter")
                .contains("- " + CitationPolicy.tag(email) + " Asked about fees")
                .contains("Do not write those tags in your answer");
    }

    @Test
    void theRegenerationPromptStatesTodaysDateAndWhenTheMeetingIsSoARecapCanSayTomorrow() {
        GeneratedDocument original = savedDocument();
        List<ChatRequest> seen = new ArrayList<>();

        service(request -> {
            seen.add(request);
            return new ChatTurnResult.FinalReply("ok");
        }).regenerate(OWNER, original.id());

        // The fixed clock is 09:00 UTC on 15 Jan, 17:00 in Singapore; the test meeting is a day later.
        assertThat(seen.get(0).systemContext())
                .contains("Today is Thu 15 Jan 2026, 17:00 SGT.")
                .contains("scheduled for Fri 16 Jan 2026, 17:00 SGT");
    }

    @Test
    void aRegeneratedVersionKeepsTheSourceChatAndTracesTheSameSources() {
        GeneratedDocument original = savedDocument();

        GeneratedDocument regenerated = service(request -> new ChatTurnResult.FinalReply("New body"))
                .regenerate(OWNER, original.id());

        assertThat(regenerated.sourceChatId()).contains(sourceChat);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SourceReference>> traced = ArgumentCaptor.forClass(List.class);
        verify(sourceReferences).saveAll(traced.capture());
        assertThat(traced.getValue()).extracting(SourceReference::contextItemId).containsExactlyInAnyOrder(crmNote.id(), email.id());
    }

    // --- the meeting's own Agent only ---------------------------------------------------------------------

    @Test
    void theMeetingsOwnAgentCanReadAndActOnItsDocuments() {
        GeneratedDocument document = savedDocument();
        DocumentReviewService service = service(request -> new ChatTurnResult.FinalReply("x"));

        assertThat(service.get(OWNER, document.id())).isSameAs(document);
        assertThat(service.sources(OWNER, document.id())).hasSize(2);
        assertThat(service.approve(OWNER, document.id()).status()).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void anotherAgentAssignedTheSameClientIsDeniedEveryActionAndNothingIsRead() {
        GeneratedDocument document = savedDocument();
        UUID cover = UUID.randomUUID();
        // The client check alone would admit the covering Agent: they are assigned this client.
        when(accessControl.authorize(cover, CLIENT)).thenReturn(new ClientAccessGrant(cover, CLIENT));
        DocumentReviewService service = service(request -> new ChatTurnResult.FinalReply("x"));
        UUID id = document.id();

        List<Runnable> actions = List.of(
                () -> service.get(cover, id),
                () -> service.sources(cover, id),
                () -> service.exportToPdf(cover, id),
                () -> service.edit(cover, id, "hijacked"),
                () -> service.approve(cover, id),
                () -> service.regenerate(cover, id));
        for (Runnable action : actions) {
            assertThatThrownBy(action::run).isInstanceOf(AccessDeniedException.class);
        }
        verify(sourceReferences, never()).findByDocumentId(any());
        verify(documents, never()).save(any());
        verify(exportPort, never()).exportToPdf(any(), any());
    }

    @Test
    void theOwnerIsDeniedWhenTheyAreNoLongerAssignedTheClient() {
        GeneratedDocument document = savedDocument();
        DocumentReviewService service = service(request -> new ChatTurnResult.FinalReply("x"));
        when(accessControl.authorize(OWNER, CLIENT)).thenThrow(new AccessDeniedException(OWNER, CLIENT));

        assertThatThrownBy(() -> service.get(OWNER, document.id())).isInstanceOf(AccessDeniedException.class);
    }
}
