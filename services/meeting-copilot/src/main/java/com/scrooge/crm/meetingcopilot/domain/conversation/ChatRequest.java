package com.scrooge.crm.meetingcopilot.domain.conversation;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import java.util.List;
import java.util.Objects;

/**
 * Everything {@link ChatCompletionPort} needs for one round of one turn: the
 * fixed system instructions, the conversation so far, the new message, which
 * tools this call may use, and (on a follow-up round within the same turn)
 * the tool calls already completed. {@link #history} never includes
 * {@link #newMessage} itself - the caller persists that turn separately
 * before calling the port.
 *
 * <p>Unlike the earlier design, no context items are embedded here up front:
 * the model asks for exactly the sources it needs via {@link #availableTools},
 * and {@code ChatService} feeds results back as {@link #completedRounds} -
 * invariant 4 (bounded context) now applies per tool call instead of once.
 */
public record ChatRequest(
        String systemContext, List<ChatMessage> history, String newMessage,
        List<String> availableTools, List<ToolRound> completedRounds) {

    public ChatRequest {
        Objects.requireNonNull(systemContext, "systemContext");
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(newMessage, "newMessage");
        Objects.requireNonNull(availableTools, "availableTools");
        Objects.requireNonNull(completedRounds, "completedRounds");
        history = List.copyOf(history);
        availableTools = List.copyOf(availableTools);
        completedRounds = List.copyOf(completedRounds);
    }

    /** A plain, single-shot completion with no tools offered - used for document regeneration. */
    public static ChatRequest withoutTools(String systemContext, List<ChatMessage> history, String newMessage) {
        return new ChatRequest(systemContext, history, newMessage, List.of(), List.of());
    }

    /** The first round of an agentic turn: tools are offered, none called yet. */
    public static ChatRequest withTools(String systemContext, List<ChatMessage> history, String newMessage, List<String> availableTools) {
        return new ChatRequest(systemContext, history, newMessage, availableTools, List.of());
    }

    /** The next round of the same turn, with one more completed tool round appended. */
    public ChatRequest withRoundAppended(ToolRound round) {
        return new ChatRequest(systemContext, history, newMessage,
                availableTools, java.util.stream.Stream.concat(completedRounds.stream(), java.util.stream.Stream.of(round)).toList());
    }

    /**
     * The fixed instruction block every conversation shares - grounding rules
     * (invariants 2, 4) plus the one formatting convention the "Prepare
     * meeting brief" quick action relies on, so no separate generation path
     * is needed for that document type.
     */
    public static String formatContext(Meeting meeting) {
        return """
                You are an assistant helping a bank Agent prepare for an upcoming client meeting.
                Meeting: %s at %s.

                You have tools to look up this client's CRM record, transactions, calendar and \
                email. Call only the tools relevant to the Agent's question - do not call every \
                tool for every question. Ground every answer only in what the tools return; if a \
                tool returns nothing relevant, say so rather than inventing an answer. Stay \
                advisory - you are drafting material for the Agent to review, never a message \
                that reaches the client. Never claim anything was sent, shared, or approved.

                If asked to prepare a meeting brief, structure your reply with these Markdown \
                headers, in this order, omitting any section with nothing to say: \
                ## Client Overview, ## Recent Developments, ## Important Transactions, \
                ## Outstanding Actions, ## Topics to Discuss, ## Suggested Questions, \
                ## Previous Interaction Summary.
                """.formatted(meeting.title(), meeting.scheduledStart());
    }

    /**
     * A fixed-context variant for regeneration: the items a document already
     * cites are known in advance (via {@code SourceReference}), so there is
     * nothing left to look up - this embeds them directly instead of offering
     * tools, matching {@link #withoutTools}.
     */
    public static String formatKnownContext(Meeting meeting, List<ContextItem> items) {
        StringBuilder text = new StringBuilder();
        text.append("You are an assistant helping a bank Agent prepare for an upcoming client meeting.\n");
        text.append("Meeting: ").append(meeting.title()).append(" at ").append(meeting.scheduledStart()).append(".\n");
        text.append("Ground your answer only in the context listed below. Stay advisory - you are drafting ")
                .append("material for the Agent to review, never a message that reaches the client.\n\n");
        text.append("Context:\n");
        for (ContextItem item : items) {
            text.append("- [").append(item.sourceKind()).append(' ').append(item.sourceRef()).append("] ")
                    .append(item.content()).append('\n');
        }
        return text.toString();
    }
}
