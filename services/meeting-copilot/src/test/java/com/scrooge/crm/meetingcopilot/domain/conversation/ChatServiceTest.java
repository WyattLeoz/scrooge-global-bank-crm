package com.scrooge.crm.meetingcopilot.domain.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Invariants 2, 4 and 5 for chat: every turn is persisted, a requested tool
 * is gathered through {@link ContextAssemblyService} and cited, a model that
 * never stops asking for tools degrades to a fallback reply instead of
 * hanging, and a throwing {@link ChatCompletionPort} does the same.
 */
class ChatServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextAssemblyService contextAssembly = mock(ContextAssemblyService.class);
    private final MeetingConversationRepository conversations = mock(MeetingConversationRepository.class);
    private final ConversationMessageRepository messages = mock(ConversationMessageRepository.class);
    private final MessageContextCitationRepository citations = mock(MessageContextCitationRepository.class);
    private final ContextItemRepository contextItems = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
    }

    private void stubEmptyConversation() {
        when(conversations.findByMeetingId(any())).thenReturn(Optional.empty());
        when(conversations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(messages.findByConversationIdOrderByOrdinalAsc(any())).thenReturn(List.of());
        when(messages.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private ChatService service(ChatCompletionPort port) {
        return new ChatService(clock, port, contextAssembly, conversations, messages, citations, contextItems, events);
    }

    @Test
    void sendMessagePersistsBothTurnsAndReturnsTheAssistantReply() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubEmptyConversation();

        ChatService service = service(request -> new ChatTurnResult.FinalReply("stub reply"));

        ConversationMessage reply = service.sendMessage(new ClientAccessGrant(agentId, clientId), meeting, "What should I know?");

        assertThat(reply.role()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(reply.content()).isEqualTo("stub reply");
        verify(messages, times(2)).save(any());
        verify(events).record(agentId, meeting.id(), clientId, "CHAT_MESSAGE_SENT", CopilotEventOutcome.SUCCEEDED, null);
    }

    @Test
    void sendMessageGathersFromARequestedToolAndRecordsItAsACitation() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubEmptyConversation();

        ContextItem crmNote = ContextItem.select(UUID.randomUUID(), UUID.randomUUID(), SourceKind.CRM_NOTE,
                "note-1", NOW, "Renewed mortgage last quarter", "CRM note", null, "hash-1", 0);
        when(contextAssembly.gatherForTool(any(), eq(meeting), eq("search_crm"))).thenReturn(List.of(crmNote));

        AtomicInteger round = new AtomicInteger();
        ChatService service = service(request -> round.getAndIncrement() == 0
                ? new ChatTurnResult.ToolCallsRequested(List.of(new ToolCall("call-1", "search_crm")))
                : new ChatTurnResult.FinalReply("Grounded reply"));

        ConversationMessage reply = service.sendMessage(new ClientAccessGrant(agentId, clientId), meeting, "What's new?");

        assertThat(reply.content()).isEqualTo("Grounded reply");
        verify(contextAssembly).gatherForTool(any(), eq(meeting), eq("search_crm"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MessageContextCitation>> captor = ArgumentCaptor.forClass(List.class);
        verify(citations).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(MessageContextCitation::contextItemId).containsExactly(crmNote.id());
    }

    @Test
    void exceedingTheToolRoundCapFallsBackToAManualPrepReplyInsteadOfHanging() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubEmptyConversation();
        when(contextAssembly.gatherForTool(any(), any(), any())).thenReturn(List.of());

        ChatService service = service(request -> new ChatTurnResult.ToolCallsRequested(List.of(new ToolCall("call", "search_crm"))));

        ConversationMessage reply = service.sendMessage(new ClientAccessGrant(agentId, clientId), meeting, "Keep asking");

        assertThat(reply.content()).contains("prepare this turn manually");
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("CHAT_REPLY_FAILED"), eq(CopilotEventOutcome.FAILED), any());
    }

    @Test
    void aThrowingCompletionPortYieldsAFallbackReplyInsteadOfAnException() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubEmptyConversation();

        ChatService service = service(request -> {
            throw new RuntimeException("model unavailable");
        });

        ConversationMessage reply = service.sendMessage(new ClientAccessGrant(agentId, clientId), meeting, "Draft a follow-up.");

        assertThat(reply.role()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(reply.content()).contains("prepare this turn manually");
        verify(events).record(agentId, meeting.id(), clientId, "CHAT_REPLY_FAILED", CopilotEventOutcome.FAILED, "model unavailable");
    }

    @Test
    void sendMessageRejectsAGrantForADifferentClient() {
        UUID agentId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, UUID.randomUUID());
        ChatService service = service(request -> new ChatTurnResult.FinalReply("x"));

        assertThatThrownBy(() ->
                service.sendMessage(new ClientAccessGrant(agentId, UUID.randomUUID()), meeting, "hi"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requireAssistantMessageRejectsTheAgentsOwnTurn() {
        UUID meetingId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        ConversationMessage agentTurn = ConversationMessage.write(UUID.randomUUID(), conversationId, MessageRole.AGENT, "hi", 0, NOW);
        when(messages.findById(agentTurn.id())).thenReturn(Optional.of(agentTurn));
        when(conversations.findById(conversationId)).thenReturn(Optional.of(MeetingConversation.start(conversationId, meetingId, NOW)));

        ChatService service = service(request -> new ChatTurnResult.FinalReply("x"));

        assertThatThrownBy(() -> service.requireAssistantMessage(meetingId, agentTurn.id()))
                .isInstanceOf(ConversationMessageNotFoundException.class);
    }

    @Test
    void requireAssistantMessageRejectsAMessageFromAnotherMeeting() {
        UUID conversationId = UUID.randomUUID();
        ConversationMessage reply = ConversationMessage.write(UUID.randomUUID(), conversationId, MessageRole.ASSISTANT, "reply", 1, NOW);
        when(messages.findById(reply.id())).thenReturn(Optional.of(reply));
        when(conversations.findById(conversationId))
                .thenReturn(Optional.of(MeetingConversation.start(conversationId, UUID.randomUUID(), NOW)));

        ChatService service = service(request -> new ChatTurnResult.FinalReply("x"));

        assertThatThrownBy(() -> service.requireAssistantMessage(UUID.randomUUID(), reply.id()))
                .isInstanceOf(ConversationMessageNotFoundException.class);
    }
}
