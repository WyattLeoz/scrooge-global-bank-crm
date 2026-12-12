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

    /**
     * @param providerState opaque continuation state the producing adapter wants handed back
     *                      unchanged with this round's results (a thinking model's assistant
     *                      turn must be replayed verbatim). Blank when the adapter needs none.
     *                      Only the adapter that produced it may read it.
     */
    record ToolCallsRequested(List<ToolCall> calls, String providerState) implements ChatTurnResult {

        public ToolCallsRequested {
            calls = List.copyOf(calls);
            providerState = providerState == null ? "" : providerState;
        }

        public ToolCallsRequested(List<ToolCall> calls) {
            this(calls, "");
        }
    }
}
