package com.scrooge.crm.meetingcopilot.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Invariants 2 and 3: promoting an assistant reply writes a
 * {@code READY_FOR_REVIEW} document, never {@code APPROVED}, with one
 * {@link SourceReference} per contributing item - the Phase 13 exit criterion
 * for this unit tier.
 */
class DocumentPromotionServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ChatService chatService = mock(ChatService.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final SourceReferenceRepository sourceReferences = mock(SourceReferenceRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
    }

    private static ContextItem item(int ordinal) {
        return ContextItem.select(
                UUID.randomUUID(), UUID.randomUUID(), SourceKind.CRM_NOTE, "note-" + ordinal,
                NOW.minus(Duration.ofDays(1)), "Content " + ordinal, "Title " + ordinal, null, "hash-" + ordinal, ordinal);
    }

    @Test
    void promoteWritesAReadyForReviewDocumentNeverApproved() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        ConversationMessage reply = ConversationMessage.write(
                UUID.randomUUID(), UUID.randomUUID(), MessageRole.ASSISTANT, "Draft brief body.", 1, NOW);
        when(chatService.requireAssistantMessage(meeting.id(), reply.id())).thenReturn(reply);
        when(chatService.citationsOf(reply.id())).thenReturn(List.of(item(0), item(1)));
        when(documents.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DocumentPromotionService service = new DocumentPromotionService(clock, chatService, documents, sourceReferences, events);

        GeneratedDocument document = service.promote(
                new ClientAccessGrant(agentId, clientId), meeting, reply.id(), DocumentKind.MEETING_BRIEF);

        assertThat(document.kind()).isEqualTo(DocumentKind.MEETING_BRIEF);
        assertThat(document.status()).isEqualTo(DocumentStatus.READY_FOR_REVIEW);
        assertThat(document.body()).isEqualTo("Draft brief body.");
    }

    @Test
    void promoteRecordsOneSourceReferencePerCitedItem() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        ConversationMessage reply = ConversationMessage.write(
                UUID.randomUUID(), UUID.randomUUID(), MessageRole.ASSISTANT, "body", 1, NOW);
        when(chatService.requireAssistantMessage(meeting.id(), reply.id())).thenReturn(reply);
        when(documents.save(any())).thenAnswer(inv -> inv.getArgument(0));
        List<ContextItem> items = List.of(item(0), item(1), item(2));
        when(chatService.citationsOf(reply.id())).thenReturn(items);

        DocumentPromotionService service = new DocumentPromotionService(clock, chatService, documents, sourceReferences, events);

        service.promote(new ClientAccessGrant(agentId, clientId), meeting, reply.id(), DocumentKind.TALKING_POINTS);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SourceReference>> captor = ArgumentCaptor.forClass(List.class);
        verify(sourceReferences).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSameSizeAs(items);
    }

    @Test
    void promoteRecordsWhichChatTheReplyCameFromSoTwoBriefsCanBeToldApart() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        UUID chatId = UUID.randomUUID();
        ConversationMessage reply = ConversationMessage.write(
                UUID.randomUUID(), chatId, MessageRole.ASSISTANT, "Brief from the pension chat.", 1, NOW);
        when(chatService.requireAssistantMessage(meeting.id(), reply.id())).thenReturn(reply);
        when(chatService.citationsOf(reply.id())).thenReturn(List.of());
        when(documents.save(any())).thenAnswer(inv -> inv.getArgument(0));

        GeneratedDocument document = new DocumentPromotionService(clock, chatService, documents, sourceReferences, events)
                .promote(new ClientAccessGrant(agentId, clientId), meeting, reply.id(), DocumentKind.MEETING_BRIEF);

        assertThat(document.sourceChatId()).contains(chatId);
        assertThat(document.createdAt()).isEqualTo(NOW);
    }

    @Test
    void aRegeneratedVersionStaysTiedToTheChatTheFirstVersionCameFrom() {
        UUID chatId = UUID.randomUUID();
        GeneratedDocument first = GeneratedDocument.generate(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "v1", chatId, NOW);

        GeneratedDocument second = GeneratedDocument.regenerate(UUID.randomUUID(), first, DocumentStatus.READY_FOR_REVIEW, "v2", NOW);

        assertThat(second.version()).isEqualTo(2);
        assertThat(second.sourceChatId()).contains(chatId);
    }

    @Test
    void aDocumentSavedBeforeChatsWereRecordedHasNoSourceChat() {
        GeneratedDocument legacy = GeneratedDocument.generate(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "old", NOW);

        assertThat(legacy.sourceChatId()).isEmpty();
    }
}
