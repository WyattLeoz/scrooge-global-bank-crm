package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Never a bare array. MVP scope: one meeting's conversation is short enough to return in full. */
public record ConversationMessagePage(List<ConversationMessageResponse> items) {

    public static ConversationMessagePage from(List<ConversationMessage> messages, Function<UUID, List<ContextItem>> citationsOf) {
        return new ConversationMessagePage(messages.stream()
                .map(message -> ConversationMessageResponse.from(message, citationsOf.apply(message.id())))
                .toList());
    }
}
