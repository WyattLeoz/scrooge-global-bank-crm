package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.List;
import java.util.Objects;

/**
 * Every tool the model called in one turn, and what each returned. Claude
 * requires parallel tool calls to be grouped - one assistant turn's worth of
 * {@code tool_use} blocks answered by one user turn's worth of matching
 * {@code tool_result} blocks - so a round is the unit replayed, not a single
 * invocation.
 */
public record ToolRound(List<ToolInvocation> invocations) {

    public ToolRound {
        Objects.requireNonNull(invocations, "invocations");
        invocations = List.copyOf(invocations);
    }
}
