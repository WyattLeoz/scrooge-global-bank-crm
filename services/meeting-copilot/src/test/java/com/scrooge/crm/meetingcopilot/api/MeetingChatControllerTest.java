package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.ChatSummary;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.OpenedChat;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Duration;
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
 * Allow and deny coverage for every endpoint in {@link MeetingChatController}: the meeting's own Agent gets
 * through, any other Agent gets 403 before anything is read or changed, and an unknown meeting or chat is 404.
 * The domain services are Mockito mocks - a slice test proves routing, validation and wiring, not business logic
 * ({@code ChatLifecycleServiceTest} and the integration tests cover that).
 */
@WebMvcTest(MeetingChatController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {MeetingAccessService.class, ChatLifecycleService.class, ChatService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class MeetingChatControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.scrooge.crm.meetingcopilot.infrastructure.security.StaffReadGuard staffReadGuard;

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final MeetingAccessService meetingAccess;
    private final ChatLifecycleService chats;
    private final ChatService chatService;

    MeetingChatControllerTest(MockMvcTester mvc, MeetingAccessService meetingAccess, ChatLifecycleService chats, ChatService chatService) {
        this.mvc = mvc;
        this.meetingAccess = meetingAccess;
        this.chats = chats;
        this.chatService = chatService;
    }

    private static Meeting meeting(UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), AGENT_ID, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    private static MeetingConversation chatOf(Meeting meeting, String title) {
        MeetingConversation chat = MeetingConversation.create(UUID.randomUUID(), meeting.id(), NOW);
        if (title != null) {
            chat.rename(title);
        }
        return chat;
    }

    private AuthorizedMeeting allow(Meeting meeting, UUID clientId) {
        AuthorizedMeeting authorized = new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting);
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenReturn(authorized);
        return authorized;
    }

    private void deny(Meeting meeting, UUID clientId) {
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenThrow(new AccessDeniedException(AGENT_ID, clientId));
    }

    private static String chatsUri(Meeting meeting) {
        return "/api/v1/meetings/" + meeting.id() + "/chats";
    }

    // --- GET /chats ---

    @Test
    void listReturnsTheMeetingsChatsWithTheFieldsTheHistoryRailShows() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, "Pension review");
        when(chats.list(meeting.id())).thenReturn(List.of(new ChatSummary(chat, 4, "Summary of holdings")));

        var result = mvc.get().uri(chatsUri(meeting)).with(user(AGENT_ID.toString()));

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[0].id").isEqualTo(chat.id().toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("Pension review");
        assertThat(result).bodyJson().extractingPath("$.items[0].messageCount").isEqualTo(4);
        assertThat(result).bodyJson().extractingPath("$.items[0].preview").isEqualTo("Summary of holdings");
        assertThat(result).bodyJson().extractingPath("$.items[0].updatedAt").isEqualTo("2026-01-15T09:00:00Z");
    }

    @Test
    void listIsForbiddenForAnotherAgentAndReadsNothing() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri(chatsUri(meeting)).with(user(AGENT_ID.toString()))).hasStatus(403);
        verifyNoInteractions(chats);
    }

    @Test
    void listOfAnUnknownMeetingIsNotFound() {
        UUID unknown = UUID.randomUUID();
        when(meetingAccess.authorize(AGENT_ID, unknown)).thenThrow(new MeetingNotFoundException(unknown));

        assertThat(mvc.get().uri("/api/v1/meetings/" + unknown + "/chats").with(user(AGENT_ID.toString()))).hasStatus(404);
    }

    @Test
    void listWithoutAuthenticationIsRejected() {
        assertThat(mvc.get().uri("/api/v1/meetings/" + UUID.randomUUID() + "/chats")).hasStatus(401);
    }

    // --- POST /chats ---

    @Test
    void openingANewChatIs201WithItsLocation() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, null);
        when(chats.open(meeting)).thenReturn(new OpenedChat(new ChatSummary(chat, 0, ""), true));

        var result = mvc.post().uri(chatsUri(meeting)).with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{}");

        assertThat(result).hasStatus(201).hasHeader("Location", chatsUri(meeting) + "/" + chat.id());
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("New chat");
    }

    @Test
    void openingWhileTheNewestChatIsStillEmptyHandsItBackWith200() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, null);
        when(chats.open(meeting)).thenReturn(new OpenedChat(new ChatSummary(chat, 0, ""), false));

        assertThat(mvc.post().uri(chatsUri(meeting)).with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.id").isEqualTo(chat.id().toString());
    }

    @Test
    void openingIsForbiddenForAnotherAgentAndCreatesNothing() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri(chatsUri(meeting)).with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatus(403);
        verifyNoInteractions(chats);
    }

    // --- PATCH /chats/{chatId} ---

    @Test
    void renamingChangesTheTitle() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, "Pension review");
        when(chats.rename(meeting.id(), chat.id(), "Pension review")).thenReturn(new ChatSummary(chat, 2, ""));

        assertThat(mvc.patch().uri(chatsUri(meeting) + "/" + chat.id()).with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Pension review\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.title").isEqualTo("Pension review");
    }

    @Test
    void archivedTrueDeletesTheChatAndRecordsItForTheCallingAgent() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        AuthorizedMeeting authorized = allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, "Old topic");
        when(chats.delete(authorized.grant(), meeting, chat.id())).thenReturn(new ChatSummary(chat, 8, ""));

        assertThat(mvc.patch().uri(chatsUri(meeting) + "/" + chat.id()).with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"archived\":true}"))
                .hasStatusOk();
        verify(chats).delete(authorized.grant(), meeting, chat.id());
        verify(chats, never()).rename(any(), any(), any());
    }

    @Test
    void aBadUpdateIs400AndChangesNothing() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        String uri = chatsUri(meeting) + "/" + UUID.randomUUID();
        var agent = user(AGENT_ID.toString());

        // archived can only ever be true (no restore); a blank, overlong or absent title is no title; {} asks for nothing.
        for (String body : List.of("{\"archived\":false}", "{\"title\":\"   \"}", "{\"title\":\"" + "x".repeat(81) + "\"}", "{}")) {
            assertThat(mvc.patch().uri(uri).with(agent).contentType(MediaType.APPLICATION_JSON).content(body))
                    .as(body).hasStatus(400);
        }
        verifyNoInteractions(chats);
    }

    @Test
    void updatingAnUnknownOrOtherMeetingsOrDeletedChatIsNotFound() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        UUID chatId = UUID.randomUUID();
        when(chats.rename(eq(meeting.id()), eq(chatId), any())).thenThrow(new ChatNotFoundException(chatId));

        assertThat(mvc.patch().uri(chatsUri(meeting) + "/" + chatId).with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .hasStatus(404);
    }

    @Test
    void updatingIsForbiddenForAnotherAgentAndChangesNothing() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.patch().uri(chatsUri(meeting) + "/" + UUID.randomUUID()).with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"archived\":true}"))
                .hasStatus(403);
        verifyNoInteractions(chats);
    }

    // --- GET /chats/{chatId}/messages ---

    @Test
    void aChatsHistoryIsReadThroughItsOwnId() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, null);
        ConversationMessage reply = ConversationMessage.write(UUID.randomUUID(), chat.id(), MessageRole.ASSISTANT, "reply", 1, NOW);
        when(chats.requireChat(meeting.id(), chat.id())).thenReturn(chat);
        when(chatService.history(chat.id())).thenReturn(List.of(reply));
        when(chatService.citationsOf(reply.id())).thenReturn(List.of());

        assertThat(mvc.get().uri(chatsUri(meeting) + "/" + chat.id() + "/messages").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].role").isEqualTo("ASSISTANT");
    }

    @Test
    void readingAChatsHistoryIsForbiddenForAnotherAgent() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri(chatsUri(meeting) + "/" + UUID.randomUUID() + "/messages").with(user(AGENT_ID.toString())))
                .hasStatus(403);
        verifyNoInteractions(chats, chatService);
    }

    @Test
    void readingTheHistoryOfAChatThatIsNotThisMeetingsIsNotFound() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        UUID foreignChat = UUID.randomUUID();
        when(chats.requireChat(meeting.id(), foreignChat)).thenThrow(new ChatNotFoundException(foreignChat));

        assertThat(mvc.get().uri(chatsUri(meeting) + "/" + foreignChat + "/messages").with(user(AGENT_ID.toString()))).hasStatus(404);
        verifyNoInteractions(chatService);
    }

    // --- POST /chats/{chatId}/messages ---

    @Test
    void aMessageIsSentIntoTheNamedChat() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        AuthorizedMeeting authorized = allow(meeting, clientId);
        MeetingConversation chat = chatOf(meeting, null);
        ConversationMessage reply = ConversationMessage.write(UUID.randomUUID(), chat.id(), MessageRole.ASSISTANT, "reply", 1, NOW);
        when(chats.requireChat(meeting.id(), chat.id())).thenReturn(chat);
        when(chatService.sendMessage(authorized.grant(), meeting, chat, "What should I know?")).thenReturn(reply);
        when(chatService.citationsOf(reply.id())).thenReturn(List.of());

        assertThat(mvc.post().uri(chatsUri(meeting) + "/" + chat.id() + "/messages").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"What should I know?\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.role").isEqualTo("ASSISTANT");
    }

    @Test
    void sendingIsForbiddenForAnotherAgentAndNothingIsSent() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri(chatsUri(meeting) + "/" + UUID.randomUUID() + "/messages").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hi\"}"))
                .hasStatus(403);
        verifyNoInteractions(chats, chatService);
    }

    @Test
    void sendingIntoAnUnknownOrDeletedChatIsNotFoundAndNothingIsSent() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        UUID chatId = UUID.randomUUID();
        when(chats.requireChat(meeting.id(), chatId)).thenThrow(new ChatNotFoundException(chatId));

        assertThat(mvc.post().uri(chatsUri(meeting) + "/" + chatId + "/messages").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hi\"}"))
                .hasStatus(404);
        verifyNoInteractions(chatService);
    }

    @Test
    void sendingBlankContentIs400() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);

        assertThat(mvc.post().uri(chatsUri(meeting) + "/" + UUID.randomUUID() + "/messages").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"\"}"))
                .hasStatus(400);
        verifyNoInteractions(chatService);
    }
}
