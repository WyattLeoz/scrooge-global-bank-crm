package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One turn of a meeting's conversation. Never the {@link ConversationMessage}
 * entity itself over HTTP. {@code sources} is exactly what grounded this one
 * reply (from {@code ChatService.citationsOf}) - empty for an Agent turn, and
 * for an assistant turn that cited nothing. {@code failed} marks the notice
 * left by a reply the model could not give: shown, but not a draft.
 * {@code citationsInferred} is true when the reply tagged none of what it looked up, so {@code sources} is
 * everything it looked up ("sources consulted") rather than what the reply relied on ("supporting sources").
 */
public record ConversationMessageResponse(
        UUID id, MessageRole role, String content, Instant createdAt, List<SourceCitationResponse> sources, boolean failed,
        boolean citationsInferred) {

    public static ConversationMessageResponse from(ConversationMessage message, List<ContextItem> citedItems) {
        return new ConversationMessageResponse(message.id(), message.role(), message.content(), message.createdAt(),
                citedItems.stream().map(SourceCitationResponse::from).toList(), message.failed(), message.citationsInferred());
    }
}
