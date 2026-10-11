package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.ContextSnapshotResponse;
import com.scrooge.crm.meetingcopilot.api.dto.ConversationMessagePage;
import com.scrooge.crm.meetingcopilot.api.dto.ConversationMessageResponse;
import com.scrooge.crm.meetingcopilot.api.dto.GeneratedDocumentResponse;
import com.scrooge.crm.meetingcopilot.api.dto.SaveAsDocumentRequest;
import com.scrooge.crm.meetingcopilot.api.dto.SendMessageRequest;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-meeting chat flow: the Agent talks to the copilot, which decides for
 * itself which authorised sources to pull from per question (invariant 4,
 * enforced inside {@link ChatService}/{@link ContextAssemblyService}) - there
 * is no manual "build a snapshot" step to call first. Every action
 * authorizes agent-to-client access first, via {@link MeetingAccessService} -
 * no client data is read before that passes (invariant 1).
 */
@RestController
@RequestMapping(path = "/api/v1/meetings/{meetingId}", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeetingConversationController {

    private final MeetingAccessService meetingAccess;
    private final ContextAssemblyService contextAssembly;
    private final ChatService chat;
    private final ChatLifecycleService chats;
    private final DocumentPromotionService documentPromotion;

    public MeetingConversationController(
            MeetingAccessService meetingAccess, ContextAssemblyService contextAssembly,
            ChatService chat, ChatLifecycleService chats, DocumentPromotionService documentPromotion) {
        this.meetingAccess = meetingAccess;
        this.contextAssembly = contextAssembly;
        this.chat = chat;
        this.chats = chats;
        this.documentPromotion = documentPromotion;
    }

    /**
     * Everything gathered for this meeting so far - a compact "about this
     * meeting" sidebar card, not a live view of every source (invariant 4 is
     * still enforced per question by {@link ChatService}, not here). Empty,
     * not a 404, before the first message is sent.
     */
    @GetMapping("/context-snapshots/latest")
    public ContextSnapshotResponse latestSnapshot(Authentication authentication, @PathVariable UUID meetingId) {
        authorize(authentication, meetingId);
        return contextAssembly.latestSnapshot(meetingId)
                .map(snapshot -> ContextSnapshotResponse.from(snapshot, contextAssembly.itemsOf(snapshot.id())))
                .orElseGet(() -> ContextSnapshotResponse.empty(meetingId));
    }

    /**
     * The single-conversation endpoint that predates multiple chats: kept working by mapping it to the meeting's
     * default chat. New callers use {@code /chats/{chatId}/messages}.
     */
    @PostMapping("/conversation/messages")
    public ConversationMessageResponse sendMessage(
            Authentication authentication, @PathVariable UUID meetingId, @Valid @RequestBody SendMessageRequest request) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        ConversationMessage reply = chat.sendMessage(
                authorized.grant(), authorized.meeting(), chats.defaultChat(authorized.meeting()), request.content());
        return ConversationMessageResponse.from(reply, chat.citationsOf(reply.id()));
    }

    @GetMapping("/conversation/messages")
    public ConversationMessagePage history(Authentication authentication, @PathVariable UUID meetingId) {
        authorize(authentication, meetingId);
        // Reading never starts a chat: no default chat yet means no history yet.
        return ConversationMessagePage.from(
                chats.findDefaultChat(meetingId).map(defaultChat -> chat.history(defaultChat.id())).orElseGet(List::of),
                chat::citationsOf);
    }

    @PostMapping("/conversation/messages/{messageId}/save-as-document")
    public GeneratedDocumentResponse saveAsDocument(
            Authentication authentication, @PathVariable UUID meetingId, @PathVariable UUID messageId,
            @Valid @RequestBody SaveAsDocumentRequest request) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        return GeneratedDocumentResponse.from(
                documentPromotion.promote(authorized.grant(), authorized.meeting(), messageId, request.kind()));
    }

    private AuthorizedMeeting authorize(Authentication authentication, UUID meetingId) {
        return meetingAccess.authorize(CallingAgent.from(authentication).agentId(), meetingId);
    }
}
