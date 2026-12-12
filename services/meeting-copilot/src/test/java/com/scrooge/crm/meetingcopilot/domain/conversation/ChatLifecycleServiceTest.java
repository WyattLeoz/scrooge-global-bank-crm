package com.scrooge.crm.meetingcopilot.domain.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Chat list, open, rename and delete. The repositories are Mockito mocks - the real queries are proved against
 * Postgres in {@code RepositoryRoundTripIT} - so what this proves is the service's own rules: soft delete, the
 * audit event, "New chat" reuse, and the two-queries-not-N+1 list.
 */
class ChatLifecycleServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CLIENT_ID = UUID.randomUUID();

    private final MeetingConversationRepository chats = mock(MeetingConversationRepository.class);
    private final ConversationMessageRepository messages = mock(ConversationMessageRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);
    private final ChatLifecycleService service = new ChatLifecycleService(Clock.fixed(NOW, ZoneOffset.UTC), chats, messages, events);

    private final Meeting meeting = Meeting.schedule(UUID.randomUUID(), AGENT_ID, CLIENT_ID, "Quarterly review",
            NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

    private MeetingConversation chat(String title) {
        MeetingConversation chat = MeetingConversation.create(UUID.randomUUID(), meeting.id(), NOW);
        if (title != null) {
            chat.rename(title);
        }
        return chat;
    }

    private void listReturns(MeetingConversation... found) {
        when(chats.findByMeetingIdAndDeletedAtIsNullOrderByLastMessageAtDescCreatedAtDesc(meeting.id())).thenReturn(List.of(found));
    }

    @Test
    void theListCarriesCountsAndOneLinePreviewsFromTwoAggregateQueriesNotOnePerChat() {
        MeetingConversation busy = chat("Pension review");
        MeetingConversation quiet = chat(null);
        listReturns(busy, quiet);
        when(messages.countByConversationIds(any())).thenReturn(List.of(new ChatMessageCount(busy.id(), 4)));
        when(messages.findLatestByConversationIds(any())).thenReturn(List.of(
                ConversationMessage.write(UUID.randomUUID(), busy.id(), MessageRole.ASSISTANT,
                        "## Summary\nThe client holds " + "x".repeat(200), 3, NOW)));

        List<ChatLifecycleService.ChatSummary> summaries = service.list(meeting.id());

        assertThat(summaries).extracting(summary -> summary.chat().id()).containsExactly(busy.id(), quiet.id());
        assertThat(summaries.get(0).messageCount()).isEqualTo(4);
        assertThat(summaries.get(0).preview()).startsWith("Summary The client holds x").hasSize(80);
        assertThat(summaries.get(1).messageCount()).isZero();
        assertThat(summaries.get(1).preview()).isEmpty();
        verify(messages, times(1)).countByConversationIds(any());
        verify(messages, times(1)).findLatestByConversationIds(any());
    }

    @Test
    void aMeetingWithNoChatsIsAnEmptyListAndRunsNoAggregateQuery() {
        listReturns();

        assertThat(service.list(meeting.id())).isEmpty();
        verify(messages, never()).countByConversationIds(any());
    }

    @Test
    void openingStartsANewChatWhenTheNewestOneHasMessages() {
        MeetingConversation busy = chat(null);
        listReturns(busy);
        when(messages.countByConversationIds(any())).thenReturn(List.of(new ChatMessageCount(busy.id(), 2)));
        when(messages.findLatestByConversationIds(any())).thenReturn(List.of());
        when(chats.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ChatLifecycleService.OpenedChat opened = service.open(meeting);

        assertThat(opened.created()).isTrue();
        assertThat(opened.summary().chat().title()).isEqualTo("New chat");
        assertThat(opened.summary().chat().isDefault()).isFalse();
        assertThat(opened.summary().messageCount()).isZero();
        verify(chats).save(any());
    }

    @Test
    void openingTwiceDoesNotPileUpBlankChatsItHandsBackTheEmptyOne() {
        MeetingConversation empty = chat(null);
        listReturns(empty);
        when(messages.countByConversationIds(any())).thenReturn(List.of());
        when(messages.findLatestByConversationIds(any())).thenReturn(List.of());

        ChatLifecycleService.OpenedChat opened = service.open(meeting);

        assertThat(opened.created()).isFalse();
        assertThat(opened.summary().chat().id()).isEqualTo(empty.id());
        verify(chats, never()).save(any());
    }

    @Test
    void renamingTrimsTheTitleAndKeepsTheChatsMessages() {
        MeetingConversation chat = chat(null);
        when(chats.findByIdAndMeetingIdAndDeletedAtIsNull(chat.id(), meeting.id())).thenReturn(Optional.of(chat));
        when(chats.save(chat)).thenReturn(chat);
        when(messages.countByConversationIds(any())).thenReturn(List.of(new ChatMessageCount(chat.id(), 6)));
        when(messages.findLatestByConversationIds(any())).thenReturn(List.of());

        ChatLifecycleService.ChatSummary renamed = service.rename(meeting.id(), chat.id(), "  Mortgage options ");

        assertThat(renamed.chat().title()).isEqualTo("Mortgage options");
        assertThat(renamed.messageCount()).isEqualTo(6);
    }

    @Test
    void renamingToABlankTitleIsRefused() {
        MeetingConversation chat = chat(null);
        when(chats.findByIdAndMeetingIdAndDeletedAtIsNull(chat.id(), meeting.id())).thenReturn(Optional.of(chat));

        assertThatThrownBy(() -> service.rename(meeting.id(), chat.id(), "   ")).isInstanceOf(IllegalArgumentException.class);
        verify(chats, never()).save(any());
    }

    @Test
    void deletingIsSoftAndAuditedWithTheChatIdNeverItsTitle() {
        MeetingConversation chat = chat("Amelia Tan SGD 20,000 transfer");
        when(chats.findByIdAndMeetingIdAndDeletedAtIsNull(chat.id(), meeting.id())).thenReturn(Optional.of(chat));
        when(chats.save(chat)).thenReturn(chat);
        when(messages.countByConversationIds(any())).thenReturn(List.of(new ChatMessageCount(chat.id(), 8)));
        when(messages.findLatestByConversationIds(any())).thenReturn(List.of());

        service.delete(new ClientAccessGrant(AGENT_ID, CLIENT_ID), meeting, chat.id());

        assertThat(chat.isDeleted()).isTrue();
        verify(chats).save(chat);
        verify(chats, never()).delete(any());
        verify(chats, never()).deleteById(any());
        verify(messages, never()).deleteAll(any());
        verify(events).record(AGENT_ID, meeting.id(), CLIENT_ID, "CHAT_DELETED", CopilotEventOutcome.SUCCEEDED, "chat " + chat.id());
    }

    @Test
    void anUnknownOrOtherMeetingsOrDeletedChatIsNotFoundAndNothingIsAudited() {
        UUID chatId = UUID.randomUUID();
        when(chats.findByIdAndMeetingIdAndDeletedAtIsNull(chatId, meeting.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireChat(meeting.id(), chatId)).isInstanceOf(ChatNotFoundException.class);
        assertThatThrownBy(() -> service.rename(meeting.id(), chatId, "x")).isInstanceOf(ChatNotFoundException.class);
        assertThatThrownBy(() -> service.delete(new ClientAccessGrant(AGENT_ID, CLIENT_ID), meeting, chatId))
                .isInstanceOf(ChatNotFoundException.class);
        verify(events, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    void theDefaultChatIsStartedOnFirstUseAndReusedAfterwards() {
        when(chats.findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(meeting.id())).thenReturn(Optional.empty());
        when(chats.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingConversation started = service.defaultChat(meeting);

        assertThat(started.isDefault()).isTrue();
        assertThat(started.title()).isEqualTo("Conversation");
        verify(chats).save(any());

        when(chats.findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(meeting.id())).thenReturn(Optional.of(started));
        assertThat(service.defaultChat(meeting)).isSameAs(started);
        verify(chats, times(1)).save(any());
    }

    @Test
    void readingTheDefaultChatNeverStartsOne() {
        when(chats.findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(meeting.id())).thenReturn(Optional.empty());

        assertThat(service.findDefaultChat(meeting.id())).isEmpty();
        verify(chats, never()).save(any());
    }

    @Test
    void titlesAreLookedUpByIdIgnoringNullsAndIncludingDeletedChats() {
        MeetingConversation deleted = chat("Deleted topic");
        deleted.delete(NOW);
        when(chats.findAllById(any())).thenReturn(List.of(deleted));

        Map<UUID, String> titles = service.titlesOf(Arrays.asList(deleted.id(), null));

        assertThat(titles).containsExactly(Map.entry(deleted.id(), "Deleted topic"));
    }
}
