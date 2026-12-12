package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Objects;

/** One turn of chat history, as {@link ChatCompletionPort} sees it. */
public record ChatMessage(MessageRole role, String content) {

    public ChatMessage {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(content, "content");
    }
}
