package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Objects;

/** One assistant reply from {@link ChatCompletionPort}. */
public record ChatReply(String content) {

    public ChatReply {
        Objects.requireNonNull(content, "content");
    }
}
