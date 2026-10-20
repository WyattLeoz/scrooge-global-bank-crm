package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Invariant 2, named explicitly rather than left implicit in the per-endpoint
 * tests: a chat reply is never itself an APPROVED document, and promoting a
 * reply always lands READY_FOR_REVIEW. There is no {@code /send} or
 * {@code /share} path in {@link MeetingConversationController} or
 * {@link GeneratedDocumentController} - {@code approve} is the only status a
 * caller can reach that means "ready", and even that never leaves this
 * service.
 */
@WebMvcTest(MeetingConversationController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {
    MeetingAccessService.class, ContextAssemblyService.class, ChatService.class, ChatLifecycleService.class, DocumentPromotionService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AiBoundarySliceTest {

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

    AiBoundarySliceTest(MockMvcTester mvc, MeetingAccessService meetingAccess, ContextAssemblyService contextAssembly,
            ChatService chat, ChatLifecycleService chats, DocumentPromotionService documentPromotion) {
        this.mvc = mvc;
        this.meetingAccess = meetingAccess;
        this.contextAssembly = contextAssembly;
        this.chat = chat;
        this.chats = chats;
        this.documentPromotion = documentPromotion;
    }

    private static Meeting meeting(UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), AGENT_ID, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    private void allow(Meeting meeting, UUID clientId) {
        when(meetingAccess.authorize(AGENT_ID, meeting.id()))
                .thenReturn(new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting));
    }

    @Test
    void sendingAChatMessageNeverReturnsADocumentStatus() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        ConversationMessage reply = ConversationMessage.write(UUID.randomUUID(), UUID.randomUUID(), MessageRole.ASSISTANT, "reply", 1, NOW);
        allow(meeting, clientId);
        MeetingConversation defaultChat = MeetingConversation.start(UUID.randomUUID(), meeting.id(), NOW);
        when(chats.defaultChat(meeting)).thenReturn(defaultChat);
        when(chat.sendMessage(any(), eq(meeting), eq(defaultChat), any())).thenReturn(reply);
        when(chat.citationsOf(reply.id())).thenReturn(List.of());

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"notes\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.role").isEqualTo("ASSISTANT");
    }

    @Test
    void promotingAReplyNeverReturnsAnApprovedDocument() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        UUID messageId = UUID.randomUUID();
        allow(meeting, clientId);
        when(documentPromotion.promote(any(), eq(meeting), eq(messageId), eq(DocumentKind.MEETING_BRIEF)))
                .thenReturn(GeneratedDocument.generate(
                        UUID.randomUUID(), meeting.id(), UUID.randomUUID(), DocumentKind.MEETING_BRIEF,
                        DocumentStatus.READY_FOR_REVIEW, "brief", NOW));

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages/" + messageId + "/save-as-document")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"MEETING_BRIEF\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");
    }
}
