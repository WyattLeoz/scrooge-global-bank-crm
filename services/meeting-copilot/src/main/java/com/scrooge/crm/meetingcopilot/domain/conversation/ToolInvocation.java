package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.Objects;

/**
 * One completed tool call, replayed back to the model as evidence of what was
 * looked up. {@link #toolCallId} and {@link #toolName} are exactly what the
 * model itself gave in the matching {@link ToolCall} - echoing them back is
 * what the wire protocol requires, not new information we invent.
 */
public record ToolInvocation(String toolCallId, String toolName, String resultContent) {

    public ToolInvocation {
        Objects.requireNonNull(toolCallId, "toolCallId");
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(resultContent, "resultContent");
    }
}
