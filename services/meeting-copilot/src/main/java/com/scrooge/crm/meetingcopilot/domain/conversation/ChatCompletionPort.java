package com.scrooge.crm.meetingcopilot.domain.conversation;

/**
 * Drafts one round of a chat turn: either a final reply, or a request to call
 * one or more tools first. A stub implementation
 * ({@code crm.copilot.ai.provider=stub}) stays the default so tests and CI
 * never depend on a live model; a real provider (Claude API) is a swap
 * behind this port, never a change to the domain.
 */
public interface ChatCompletionPort {

    ChatTurnResult reply(ChatRequest request);
}
