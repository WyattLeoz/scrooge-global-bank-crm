package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Allow and deny coverage for every endpoint in {@link MeetingConversationController}.
 * There is no manual "build a snapshot" endpoint any more - retrieval happens
 * per question, inside {@link ChatService}.
 */
@WebMvcTest(MeetingConversationController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {
    MeetingAccessService.class, ContextAssemblyService.class, ChatService.class, ChatLifecycleService.class, DocumentPromotionService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class MeetingConversationControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.scrooge.crm.meetingcopilot.infrastructure.security.StaffReadGuard staffReadGuard;

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final MeetingAccessService meetingAccess;
    private final ContextAssemblyService contextAssembly;
    private final ChatService chat;
    private final ChatLifecycleService chats;
    private final DocumentPromotionService documentPromotion;

    MeetingConversationControllerTest(MockMvcTester mvc, MeetingAccessService meetingAccess, ContextAssemblyService contextAssembly,
            ChatService chat, ChatLifecycleService chats, DocumentPromotionService documentPromotion) {
        this.mvc = mvc;
        this.meetingAccess = meetingAccess;
        this.contextAssembly = contextAssembly;
        this.chat = chat;
        this.chats = chats;
        this.documentPromotion = documentPromotion;
    }

    /** The legacy endpoints talk to the meeting's default chat; this stubs it into existence for {@code meeting}. */
    private MeetingConversation defaultChatOf(Meeting meeting) {
        MeetingConversation defaultChat = MeetingConversation.start(UUID.randomUUID(), meeting.id(), NOW);
        when(chats.defaultChat(meeting)).thenReturn(defaultChat);
        when(chats.findDefaultChat(meeting.id())).thenReturn(Optional.of(defaultChat));
        return defaultChat;
    }

    private static Meeting meeting(UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), AGENT_ID, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    private static MeetingContextSnapshot snapshot(UUID meetingId) {
        return MeetingContextSnapshot.build(UUID.randomUUID(), meetingId, NOW, 1, 20, NOW);
    }

    private static ContextItem contextItem(UUID snapshotId) {
        return ContextItem.select(UUID.randomUUID(), snapshotId, SourceKind.CRM_NOTE, "note-1", NOW, "content", "Title", null, "hash", 0);
    }

    private static ConversationMessage assistantMessage() {
        return ConversationMessage.write(UUID.randomUUID(), UUID.randomUUID(), MessageRole.ASSISTANT, "reply", 1, NOW);
    }

    private static GeneratedDocument document(UUID meetingId, DocumentKind kind) {
        return GeneratedDocument.generate(UUID.randomUUID(), meetingId, UUID.randomUUID(), kind, DocumentStatus.READY_FOR_REVIEW, "body", NOW);
    }

    private AuthorizedMeeting allow(Meeting meeting, UUID clientId) {
        AuthorizedMeeting authorized = new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting);
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenReturn(authorized);
        return authorized;
    }

    private void deny(Meeting meeting, UUID clientId) {
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenThrow(new AccessDeniedException(AGENT_ID, clientId));
    }

    // --- GET /context-snapshots/latest ---

    @Test
    void latestSnapshotSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = snapshot(meeting.id());
        allow(meeting, clientId);
        when(contextAssembly.latestSnapshot(meeting.id())).thenReturn(Optional.of(snap));
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of(contextItem(snap.id())));

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.itemCount").isEqualTo(1);
    }

    @Test
    void latestSnapshotFlagsAReFetchedSourcesOlderRowAsSupersededAndCountsTheSourceOnce() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = snapshot(meeting.id());
        ContextItem snippet = ContextItem.select(UUID.randomUUID(), snap.id(), SourceKind.GMAIL_THREAD, "msg-1", NOW, "old snippet", "Re: Review", null, "h1", 0);
        ContextItem body = ContextItem.select(UUID.randomUUID(), snap.id(), SourceKind.GMAIL_THREAD, "msg-1", NOW, "the full body of the email", "Re: Review", null, "h2", 1);
        allow(meeting, clientId);
        when(contextAssembly.latestSnapshot(meeting.id())).thenReturn(Optional.of(snap));
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of(snippet, body));

        var json = assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson();

        json.extractingPath("$.itemCount").isEqualTo(1);
        json.extractingPath("$.budgetUsed").isEqualTo(body.content().length());
        // Both rows are still listed, so an older answer can preview exactly what it cited.
        json.extractingPath("$.items[0].superseded").isEqualTo(true);
        json.extractingPath("$.items[1].superseded").isEqualTo(false);
    }

    @Test
    void latestSnapshotIsEmptyBeforeTheConversationHasStarted() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        when(contextAssembly.latestSnapshot(meeting.id())).thenReturn(Optional.empty());

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.itemCount").isEqualTo(0);
    }

    @Test
    void latestSnapshotIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- POST /conversation/messages ---

    @Test
    void sendMessageSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        ConversationMessage reply = assistantMessage();
        MeetingConversation defaultChat = defaultChatOf(meeting);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), eq("What should I know?"))).thenReturn(reply);
        when(chat.citationsOf(reply.id())).thenReturn(List.of());

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"What should I know?\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.role").isEqualTo("ASSISTANT");
    }

    @Test
    void aFailureNoticeIsReportedAsFailedSoTheAppNeverOffersItAsADraft() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        ConversationMessage real = assistantMessage();
        ConversationMessage notice = ConversationMessage.writeFailedReply(UUID.randomUUID(), UUID.randomUUID(), "notice", 3, NOW);
        MeetingConversation defaultChat = defaultChatOf(meeting);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), eq("real"))).thenReturn(real);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), eq("broken"))).thenReturn(notice);
        when(chat.citationsOf(any())).thenReturn(List.of());

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"real\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.failed").isEqualTo(false);
        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"broken\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.failed").isEqualTo(true);
    }

    @Test
    void aReplyThatTaggedNothingIsReportedAsInferredSoTheAppCallsItsSourcesConsulted() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        ConversationMessage tagged = assistantMessage();
        ConversationMessage untagged = ConversationMessage.writeReplyWithInferredSources(UUID.randomUUID(), UUID.randomUUID(), "reply", 5, NOW);
        MeetingConversation defaultChat = defaultChatOf(meeting);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), eq("tagged"))).thenReturn(tagged);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), eq("untagged"))).thenReturn(untagged);
        when(chat.citationsOf(any())).thenReturn(List.of());

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"tagged\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.citationsInferred").isEqualTo(false);
        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString())).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"untagged\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.citationsInferred").isEqualTo(true);
    }

    @Test
    void sendMessageIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hi\"}"))
                .hasStatus(403);
    }

    @Test
    void sendMessageRejectsBlankContent() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"\"}"))
                .hasStatus(400);
    }

    // --- GET /conversation/messages ---

    @Test
    void historySucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        ConversationMessage reply = assistantMessage();
        MeetingConversation defaultChat = defaultChatOf(meeting);
        when(chat.history(defaultChat.id())).thenReturn(List.of(reply));
        when(chat.citationsOf(reply.id())).thenReturn(List.of());

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].role").isEqualTo("ASSISTANT");
    }

    @Test
    void readingHistoryBeforeAnyChatExistsIsEmptyAndStartsNoChat() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        when(chats.findDefaultChat(meeting.id())).thenReturn(Optional.empty());

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items").asList().isEmpty();
        verify(chats, never()).defaultChat(any());
    }

    @Test
    void historyIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- POST /conversation/messages/{messageId}/save-as-document ---

    @Test
    void saveAsDocumentSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        UUID messageId = UUID.randomUUID();
        allow(meeting, clientId);
        when(documentPromotion.promote(any(), eq(meeting), eq(messageId), eq(DocumentKind.MEETING_BRIEF)))
                .thenReturn(document(meeting.id(), DocumentKind.MEETING_BRIEF));

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages/" + messageId + "/save-as-document")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"MEETING_BRIEF\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void saveAsDocumentIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages/" + UUID.randomUUID() + "/save-as-document")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"MEETING_BRIEF\"}"))
                .hasStatus(403);
    }

    @Test
    void saveAsDocumentRejectsAMissingKind() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages/" + UUID.randomUUID() + "/save-as-document")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .hasStatus(400);
    }
}
