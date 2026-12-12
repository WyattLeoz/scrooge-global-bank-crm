package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.ChatPage;
import com.scrooge.crm.meetingcopilot.api.dto.ChatResponse;
import com.scrooge.crm.meetingcopilot.api.dto.ConversationMessagePage;
import com.scrooge.crm.meetingcopilot.api.dto.ConversationMessageResponse;
import com.scrooge.crm.meetingcopilot.api.dto.SendMessageRequest;
import com.scrooge.crm.meetingcopilot.api.dto.UpdateChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.ChatSummary;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.OpenedChat;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A meeting's chats: list, open, rename, delete, and the messages inside one. Each chat keeps its own history;
 * the context the copilot has gathered stays the meeting's, shared by all of them.
 *
 * <p>Every method authorizes through {@link MeetingAccessService} first (404 for an unknown meeting, 403 unless
 * the meeting is the calling Agent's), then resolves the chat <em>through that meeting</em>, so a chat id from
 * another meeting is a 404 exactly like one that does not exist. There is no DELETE verb: deleting a chat is
 * {@code PATCH {"archived": true}} - soft, audited, and one-way.
 */
@RestController
@RequestMapping(path = "/api/v1/meetings/{meetingId}/chats", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeetingChatController {

    private final MeetingAccessService meetingAccess;
    private final ChatLifecycleService chatLifecycle;
    private final ChatService chatService;

    public MeetingChatController(MeetingAccessService meetingAccess, ChatLifecycleService chatLifecycle, ChatService chatService) {
        this.meetingAccess = meetingAccess;
        this.chatLifecycle = chatLifecycle;
        this.chatService = chatService;
    }

    @GetMapping
    public ChatPage list(Authentication authentication, @PathVariable UUID meetingId) {
        authorize(authentication, meetingId);
        return ChatPage.from(chatLifecycle.list(meetingId));
    }

    /** 201 for a new chat; 200 with the existing chat when the newest one is still empty. The body is ignored. */
    @PostMapping
    public ResponseEntity<ChatResponse> open(Authentication authentication, @PathVariable UUID meetingId) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        OpenedChat opened = chatLifecycle.open(authorized.meeting());
        ChatResponse body = ChatResponse.from(opened.summary());
        return opened.created()
                ? ResponseEntity.created(URI.create("/api/v1/meetings/" + meetingId + "/chats/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }

    @PatchMapping(path = "/{chatId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ChatResponse update(
            Authentication authentication, @PathVariable UUID meetingId, @PathVariable UUID chatId,
            @Valid @RequestBody UpdateChatRequest request) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        ChatSummary summary = null;
        if (request.title() != null) {
            summary = chatLifecycle.rename(meetingId, chatId, request.title());
        }
        if (request.archived() != null) {
            summary = chatLifecycle.delete(authorized.grant(), authorized.meeting(), chatId);
        }
        // Validation guarantees one of the two was present.
        return ChatResponse.from(summary);
    }

    @GetMapping("/{chatId}/messages")
    public ConversationMessagePage history(Authentication authentication, @PathVariable UUID meetingId, @PathVariable UUID chatId) {
        authorize(authentication, meetingId);
        MeetingConversation conversation = chatLifecycle.requireChat(meetingId, chatId);
        return ConversationMessagePage.from(chatService.history(conversation.id()), chatService::citationsOf);
    }

    @PostMapping(path = "/{chatId}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ConversationMessageResponse sendMessage(
            Authentication authentication, @PathVariable UUID meetingId, @PathVariable UUID chatId,
            @Valid @RequestBody SendMessageRequest request) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        MeetingConversation conversation = chatLifecycle.requireChat(meetingId, chatId);
        ConversationMessage reply = chatService.sendMessage(authorized.grant(), authorized.meeting(), conversation, request.content());
        return ConversationMessageResponse.from(reply, chatService.citationsOf(reply.id()));
    }

    private AuthorizedMeeting authorize(Authentication authentication, UUID meetingId) {
        return meetingAccess.authorize(CallingAgent.from(authentication).agentId(), meetingId);
    }
}
