package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Objects;

/** One tool the model asked to call, by the id and name it gave. */
public record ToolCall(String id, String name) {

    public ToolCall {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
