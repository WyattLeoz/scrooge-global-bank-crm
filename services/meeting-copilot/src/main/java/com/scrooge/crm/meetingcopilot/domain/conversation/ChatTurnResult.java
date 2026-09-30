package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.List;

/**
 * What {@link ChatCompletionPort#reply} produced for one round: either the
 * model is done and has an answer, or it wants to call one or more tools
 * before it can answer (invariant 4 applied per call - see {@code ChatService}).
 */
public sealed interface ChatTurnResult {

    record FinalReply(String content) implements ChatTurnResult {
    }

    record ToolCallsRequested(List<ToolCall> calls) implements ChatTurnResult {
    }
}
